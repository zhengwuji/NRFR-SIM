package main

import (
	"context"
	"errors"
	"fmt"
	"os"
	"os/exec"
	"path"
	"path/filepath"
	"runtime"
	"strings"
	"sync"
	"time"

	"github.com/electricbubble/gadb"
	wailsruntime "github.com/wailsapp/wails/v2/pkg/runtime"
)

// App struct
type App struct {
	ctx context.Context

	// ADB 服务与连接状态
	adbMu         sync.Mutex
	adbClient     gadb.Client
	adbReady      bool
	adbPath       string
	adbInitErr    string
	adbServerAddr string
	// weStartedADB 标记 adb server 是否由本程序启动,
	// 退出时只回收自己启动的 server,避免干扰用户其他 adb 会话。
	weStartedADB bool

	// 当前选中的设备
	deviceMu       sync.RWMutex
	selectedDevice *gadb.Device
	selectedSerial string

	// killOnce 保证 WindowClose 与 OnShutdown 只关闭一次 ADB server
	killOnce sync.Once

	// 用户配置目录覆盖（测试使用），为空时使用 os.UserConfigDir()/nrfr-client
	cfgMu  sync.Mutex
	cfgDir string

	// 诊断日志
	logMu            sync.Mutex
	logs             *ringBuffer
	lastDeviceStates map[string]string
}

// DeviceInfo 设备信息结构
type DeviceInfo struct {
	Serial  string `json:"serial"`
	State   string `json:"state"`
	Product string `json:"product"`
	Model   string `json:"model"`
}

// NrfrStatus 描述手机端 Nrfr 的安装/更新状态与检测错误。
// Installed=false 且 Error="" 表示确认未安装；Error 非空表示检测失败而非未安装。
type NrfrStatus struct {
	Installed   bool   `json:"installed"`
	NeedUpdate  bool   `json:"needUpdate"`
	Version     string `json:"version"`
	Error       string `json:"error"`
	UpdateError string `json:"updateError"`
}

// AppStatus 应用状态结构
type AppStatus struct {
	Shizuku      bool       `json:"shizuku"`
	ShizukuError string     `json:"shizukuError"`
	Nrfr         NrfrStatus `json:"nrfr"`
	Errors       []string   `json:"errors"`
}

// NewApp creates a new App application struct
func NewApp() *App {
	return &App{logs: newRingBuffer(defaultLogCapacity)}
}

// adbCmdTimeout 构造带超时控制的 adb 命令。
func (a *App) adbCmdTimeout(timeout time.Duration, args ...string) (*exec.Cmd, context.CancelFunc) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	cmd := exec.CommandContext(ctx, a.adbPath, args...)
	hideWindow(cmd)
	return cmd, cancel
}

// userConfigDir 返回用户配置目录（%APPDATA%/nrfr-client 或 os.UserConfigDir()/nrfr-client），
// 无线历史、方案缓存和日志都写在这里，绝不写入仓库目录。
func (a *App) userConfigDir() (string, error) {
	a.cfgMu.Lock()
	override := a.cfgDir
	a.cfgMu.Unlock()
	if override != "" {
		if err := os.MkdirAll(override, 0o700); err != nil {
			return "", fmt.Errorf("创建配置目录失败: %v", err)
		}
		return override, nil
	}
	base, err := os.UserConfigDir()
	if err != nil || strings.TrimSpace(base) == "" {
		home, herr := os.UserHomeDir()
		if herr != nil {
			return "", fmt.Errorf("无法确定用户配置目录: %v", err)
		}
		base = filepath.Join(home, ".config")
	}
	dir := filepath.Join(base, "nrfr-client")
	if err := os.MkdirAll(dir, 0o700); err != nil {
		return "", fmt.Errorf("创建用户配置目录失败: %v", err)
	}
	return dir, nil
}

// appInstallDir 返回可执行文件所在目录。
func appInstallDir() string {
	execPath, err := os.Executable()
	if err != nil {
		return ""
	}
	return filepath.Dir(execPath)
}

// resolveADBPath 查找 adb 可执行文件：内置 platform-tools → PATH → Android SDK。
func (a *App) resolveADBPath() string {
	adbName := "adb"
	if runtime.GOOS == "windows" {
		adbName = "adb.exe"
	}
	if execDir := appInstallDir(); execDir != "" {
		candidates := []string{
			filepath.Join(execDir, "platform-tools", adbName),
			filepath.Join(execDir, "resources", "platform-tools", adbName),
		}
		if runtime.GOOS == "darwin" {
			// macOS .app: <App>.app/Contents/MacOS/<bin> → <App>.app/Contents/Resources
			candidates = append(candidates, filepath.Join(execDir, "..", "Resources", "platform-tools", adbName))
		}
		for _, bundled := range candidates {
			if st, statErr := os.Stat(bundled); statErr == nil && !st.IsDir() {
				return bundled
			}
		}
	}

	if pathFound, err := exec.LookPath("adb"); err == nil && pathFound != "" {
		return pathFound
	}

	if runtime.GOOS == "windows" {
		androidHome := os.Getenv("ANDROID_HOME")
		if androidHome == "" {
			androidHome = filepath.Join(os.Getenv("LOCALAPPDATA"), "Android", "Sdk")
		}
		candidate := filepath.Join(androidHome, "platform-tools", "adb.exe")
		if _, statErr := os.Stat(candidate); statErr == nil {
			return candidate
		}
		return "adb.exe"
	}
	if androidHome := os.Getenv("ANDROID_HOME"); androidHome != "" {
		candidate := filepath.Join(androidHome, "platform-tools", "adb")
		if _, statErr := os.Stat(candidate); statErr == nil {
			return candidate
		}
	}
	return "adb"
}

// ensureADBClient 建立到 ADB server 的连接；故障后可重复调用以自动恢复。
// 支持 ADB_SERVER_SOCKET / ANDROID_ADB_SERVER_PORT 指定的非默认地址。
func (a *App) ensureADBClient() error {
	a.adbMu.Lock()
	defer a.adbMu.Unlock()

	if a.adbReady {
		return nil
	}
	if a.adbPath == "" {
		a.adbPath = a.resolveADBPath()
	}
	ep := resolveADBEndpoint()
	a.adbServerAddr = ep.String()

	// 先用 gadb socket 探测已有 adb server（避免干扰用户现有会话）
	if client, probeErr := gadb.NewClientWith(ep.Host, ep.Port); probeErr == nil {
		if _, err := client.ServerVersion(); err == nil {
			a.adbClient = client
			a.adbReady = true
			a.adbInitErr = ""
			return nil
		}
	}

	startCmd, cancelStart := a.adbCmdTimeout(10*time.Second, "start-server")
	output, err := startCmd.CombinedOutput()
	cancelStart()
	if err != nil {
		a.adbInitErr = fmt.Sprintf("未找到或无法启动 ADB（%s，%s）: %v %s", a.adbPath, ep.String(), err, strings.TrimSpace(string(output)))
		a.logf(logLevelError, "%s", a.adbInitErr)
		return fmt.Errorf("%s", a.adbInitErr)
	}
	a.weStartedADB = true

	client, err := gadb.NewClientWith(ep.Host, ep.Port)
	if err != nil {
		a.adbInitErr = fmt.Sprintf("连接 ADB 服务失败（%s）: %v", ep.String(), err)
		a.logf(logLevelError, "%s", a.adbInitErr)
		return fmt.Errorf("%s", a.adbInitErr)
	}
	a.adbClient = client
	a.adbReady = true
	a.adbInitErr = ""
	a.logf(logLevelInfo, "ADB 服务已就绪（%s，来源 %s）", ep.String(), ep.Source)
	return nil
}

// invalidateADB 重置 adbReady 与缓存的 client，使下一次操作自动重连/重启 ADB server。
func (a *App) invalidateADB() {
	a.adbMu.Lock()
	wasReady := a.adbReady
	a.adbReady = false
	a.adbClient = gadb.Client{}
	a.adbInitErr = ""
	a.adbMu.Unlock()
	if wasReady {
		a.logf(logLevelWarn, "ADB 服务连接异常，已重置连接状态，下次操作将自动重连/重启 ADB")
	}
}

// handleADBError 在 ADB 服务/连接类错误时自动重置状态（允许下一次调用重试恢复）。
func (a *App) handleADBError(err error) {
	if err != nil && isADBConnectionError(err.Error()) {
		a.invalidateADB()
	}
}

// deviceShell 执行 adb shell 命令，统一处理连接类错误。
func (a *App) deviceShell(dev *gadb.Device, command string, args ...string) (string, error) {
	out, err := dev.RunShellCommand(command, args...)
	if err != nil {
		a.handleADBError(err)
	}
	return out, err
}

// currentDevice 返回当前选中的设备（未选择时返回中文错误）。
func (a *App) currentDevice() (*gadb.Device, error) {
	a.deviceMu.RLock()
	defer a.deviceMu.RUnlock()
	if a.selectedDevice == nil {
		return nil, errors.New("未选择设备，请先在步骤 1 选择设备")
	}
	dev := *a.selectedDevice
	return &dev, nil
}

// currentSerial 返回当前选中的设备序列号（可能为空）。
func (a *App) currentSerial() string {
	a.deviceMu.RLock()
	defer a.deviceMu.RUnlock()
	return a.selectedSerial
}

// startup is called when the app starts. The context is saved
func (a *App) startup(ctx context.Context) {
	a.ctx = ctx
	a.adbPath = a.resolveADBPath()
	a.logf(logLevelInfo, "客户端启动，版本 %s，ADB: %s", resolvedAppVersion(), a.adbPath)
	if err := a.ensureADBClient(); err != nil {
		wailsruntime.LogError(ctx, err.Error())
	}
}

// shutdown is called when the app is closing
func (a *App) shutdown(ctx context.Context) {
	a.killADBServer()
}

// killADBServer 仅在 server 由本程序启动时关闭它。
// 使用 sync.Once 防止 WindowClose 与 OnShutdown 重复调用。
func (a *App) killADBServer() {
	a.killOnce.Do(func() {
		a.adbMu.Lock()
		started := a.weStartedADB
		path := a.adbPath
		a.weStartedADB = false
		a.adbReady = false
		a.adbClient = gadb.Client{}
		a.adbMu.Unlock()

		if !started || path == "" {
			return
		}
		cmd, cancel := a.adbCmdTimeout(5*time.Second, "kill-server")
		defer cancel()
		if err := cmd.Run(); err != nil && a.ctx != nil {
			wailsruntime.LogError(a.ctx, fmt.Sprintf("关闭ADB服务器失败: %v", err))
		}
		a.logf(logLevelInfo, "已关闭由本程序启动的 ADB 服务器")
	})
}

// listDevicesText 通过 adb CLI 读取 `adb devices -l` 原始输出。
func (a *App) listDevicesText() (string, error) {
	if err := a.ensureADBClient(); err != nil {
		return "", err
	}
	text, err := a.runADBCLI(8*time.Second, "devices", "-l")
	if err != nil {
		if text != "" {
			return text, errors.New(text)
		}
		return text, err
	}
	if isADBConnectionError(text) && !strings.Contains(text, "device") {
		return text, errors.New(text)
	}
	return text, nil
}

// GetDevices 获取已连接的设备列表（含 state：device / unauthorized / offline 等）。
// 当 ADB 服务中途崩溃时自动重置连接并重试一次。
func (a *App) GetDevices() ([]DeviceInfo, error) {
	text, err := a.listDevicesText()
	if err != nil && isADBConnectionError(err.Error()) {
		a.invalidateADB()
		if retryErr := a.ensureADBClient(); retryErr == nil {
			text, err = a.listDevicesText()
		}
	}
	if err != nil {
		a.logf(logLevelError, "获取设备列表失败: %s", summarizeOutput(text, err))
		return nil, fmt.Errorf("获取设备列表失败: %v", err)
	}

	devices := parseAdbDevicesOutput(text)
	a.logDeviceChanges(devices)
	return devices, nil
}

// PairWirelessADB 无线调试配对（Android 11+）
func (a *App) PairWirelessADB(address, code string) (string, error) {
	address = normalizeWirelessAddress(address)
	code = strings.TrimSpace(code)
	if err := validateWirelessAddress(address); err != nil {
		return "", err
	}
	if err := validatePairingCode(code); err != nil {
		return "", err
	}
	if err := a.ensureADBClient(); err != nil {
		return "", err
	}

	out, err := a.runADBCLI(20*time.Second, "pair", address, code)
	lower := strings.ToLower(out)
	failed := err != nil || strings.Contains(lower, "failed") || strings.Contains(lower, "error:") || strings.Contains(lower, "cannot")
	a.logf(logLevelInfo, "无线配对 %s: %s", address, summarizeOutput(out, err))
	if failed {
		hint := wirelessErrorHint("pair", out+" "+errorText(err))
		return out, fmt.Errorf("%s（ADB 输出: %s）", hint, summarizeOutput(out, err))
	}
	return out, nil
}

// ConnectWirelessADB 无线 ADB 连接；成功后记住地址用于一键重连。
func (a *App) ConnectWirelessADB(address string) (string, error) {
	address = normalizeWirelessAddress(address)
	if err := validateWirelessAddress(address); err != nil {
		return "", err
	}
	if err := a.ensureADBClient(); err != nil {
		return "", err
	}

	out, err := a.runADBCLI(10*time.Second, "connect", address)
	lower := strings.ToLower(out)
	success := err == nil &&
		(strings.Contains(lower, "connected to") || strings.Contains(lower, "already connected to")) &&
		!strings.Contains(lower, "unable") && !strings.Contains(lower, "cannot") && !strings.Contains(lower, "failed")
	a.logf(logLevelInfo, "无线连接 %s: %s", address, summarizeOutput(out, err))
	if !success {
		hint := wirelessErrorHint("connect", out+" "+errorText(err))
		return out, fmt.Errorf("%s（ADB 输出: %s）", hint, summarizeOutput(out, err))
	}
	if merr := a.rememberWirelessEndpoint(address); merr != nil {
		a.logf(logLevelWarn, "保存无线 ADB 历史失败: %v", merr)
	}
	return out, nil
}

// SelectDevice 选择设备；仅允许 state=device 的设备进入下一步。
func (a *App) SelectDevice(serial string) error {
	serial = strings.TrimSpace(serial)
	if serial == "" {
		return errors.New("设备序列号为空")
	}
	devices, err := a.GetDevices()
	if err != nil {
		return err
	}
	var found *DeviceInfo
	for i := range devices {
		if devices[i].Serial == serial {
			found = &devices[i]
			break
		}
	}
	if found == nil {
		return fmt.Errorf("未找到设备: %s（请确认已连接并在手机上授权 USB 调试）", serial)
	}
	if found.State != "device" {
		return deviceStateError(serial, found.State)
	}
	if err := a.ensureADBClient(); err != nil {
		return err
	}

	dev, err := a.findGadbDevice(serial)
	if err != nil {
		return err
	}
	a.deviceMu.Lock()
	a.selectedDevice = dev
	a.selectedSerial = serial
	a.deviceMu.Unlock()
	a.logf(logLevelInfo, "已选择设备 %s（%s）", serial, deviceDisplayName(*found))
	return nil
}

// findGadbDevice 在 gadb 设备列表中查找指定序列号，连接类错误时自动重试一次。
func (a *App) findGadbDevice(serial string) (*gadb.Device, error) {
	a.adbMu.Lock()
	client := a.adbClient
	a.adbMu.Unlock()

	devices, err := client.DeviceList()
	if err != nil && isADBConnectionError(err.Error()) {
		a.invalidateADB()
		if retryErr := a.ensureADBClient(); retryErr == nil {
			a.adbMu.Lock()
			client = a.adbClient
			a.adbMu.Unlock()
			devices, err = client.DeviceList()
		}
	}
	if err != nil {
		a.handleADBError(err)
		return nil, fmt.Errorf("获取设备列表失败: %v", err)
	}
	for _, device := range devices {
		if device.Serial() == serial {
			d := device
			return &d, nil
		}
	}
	return nil, fmt.Errorf("未找到设备: %s（设备可能已断开，请重新连接）", serial)
}

func deviceDisplayName(info DeviceInfo) string {
	name := info.Model
	if name == "" {
		name = info.Product
	}
	if name == "" {
		name = info.Serial
	}
	return name
}

func errorText(err error) string {
	if err == nil {
		return ""
	}
	return err.Error()
}

// CheckApps 检查必要的应用是否已安装。
// 区分“未安装”（Installed=false 且 Error 为空）与“检测失败”（Error 非空），
// 且检测失败时返回 error 透传到前端。
func (a *App) CheckApps() (AppStatus, error) {
	var status AppStatus
	status.Errors = []string{}
	if _, err := a.currentDevice(); err != nil {
		status.Errors = append(status.Errors, err.Error())
		return status, err
	}

	var installErrs []string
	var otherErrs []string

	shizukuInstalled, err := a.isPackageInstalled("moe.shizuku.privileged.api")
	if err != nil {
		status.Shizuku = false
		status.ShizukuError = err.Error()
		installErrs = append(installErrs, "检测 Shizuku 安装状态失败: "+err.Error())
		a.logf(logLevelError, "检测 Shizuku 失败: %v", err)
	} else {
		status.Shizuku = shizukuInstalled
	}

	installed, err := a.isPackageInstalled(nrfrPackage)
	if err != nil {
		status.Nrfr.Installed = false
		status.Nrfr.Error = err.Error()
		installErrs = append(installErrs, "检测 Nrfr 安装状态失败: "+err.Error())
		a.logf(logLevelError, "检测 Nrfr 失败: %v", err)
	} else {
		status.Nrfr.Installed = installed
		if installed {
			if v, verr := a.GetAppVersion(nrfrPackage); verr == nil {
				status.Nrfr.Version = v
			}
			needUpdate, uerr := a.CheckNrfrUpdate()
			if uerr != nil {
				status.Nrfr.UpdateError = uerr.Error()
				otherErrs = append(otherErrs, "检查 Nrfr 更新失败: "+uerr.Error())
				a.logf(logLevelError, "检查 Nrfr 更新失败: %v", uerr)
			} else {
				status.Nrfr.NeedUpdate = needUpdate
			}
		}
	}

	status.Errors = append(status.Errors, installErrs...)
	status.Errors = append(status.Errors, otherErrs...)
	// 安装状态检测失败会阻止进入下一步并返回 error；
	// 仅版本更新检查失败时错误已写入 status.Nrfr.UpdateError 透传给前端，不阻断后续安装/使用流程。
	if len(installErrs) > 0 {
		return status, errors.New(strings.Join(installErrs, "；"))
	}
	return status, nil
}

// isPackageInstalled 检查包是否已安装（逐行精确匹配，消除前缀误匹配）。
func (a *App) isPackageInstalled(packageName string) (bool, error) {
	dev, err := a.currentDevice()
	if err != nil {
		return false, err
	}
	output, err := a.deviceShell(dev, "pm", "list", "packages", packageName)
	if err != nil {
		return false, fmt.Errorf("执行 pm list packages 失败: %v", err)
	}
	return packageInstalledInOutput(output, packageName)
}

// installApk 推送并安装 APK 到设备。
// 无论安装成功还是失败，都通过 defer 清理 /data/local/tmp 下的临时 APK。
func (a *App) installApk(localPath, remotePath string) error {
	dev, err := a.currentDevice()
	if err != nil {
		return err
	}
	if _, err := os.Stat(localPath); err != nil {
		return fmt.Errorf("apk 文件不存在: %s", localPath)
	}

	file, err := os.Open(localPath)
	if err != nil {
		return fmt.Errorf("打开 APK 文件失败: %v", err)
	}
	defer file.Close()

	defer func() {
		if _, rmErr := a.deviceShell(dev, "rm", "-f", remotePath); rmErr != nil {
			if a.ctx != nil {
				wailsruntime.LogWarning(a.ctx, fmt.Sprintf("清理临时文件失败: %v", rmErr))
			}
			a.logf(logLevelWarn, "清理临时 APK 失败: %s（%v）", remotePath, rmErr)
		}
	}()

	a.logf(logLevelInfo, "开始推送 APK: %s -> %s", filepath.Base(localPath), remotePath)
	if err := dev.Push(file, remotePath, time.Now()); err != nil {
		a.handleADBError(err)
		a.logf(logLevelError, "推送 APK 失败: %s（%v）", filepath.Base(localPath), err)
		return fmt.Errorf("推送 APK 文件失败: %v", err)
	}

	out, err := a.deviceShell(dev, "pm", "install", "-r", remotePath)
	if err != nil || !strings.Contains(out, "Success") {
		a.logf(logLevelError, "安装 APK 失败: %s -> %s", filepath.Base(localPath), summarizeOutput(out, err))
		if err != nil {
			return fmt.Errorf("安装失败: %v %s", err, strings.TrimSpace(out))
		}
		return fmt.Errorf("安装失败: %s", strings.TrimSpace(out))
	}
	a.logf(logLevelInfo, "安装 APK 成功: %s", filepath.Base(localPath))
	return nil
}

// resourceApkDirs 返回内置资源目录候选（Windows/Linux: <exeDir>/resources；
// macOS .app: <App>.app/Contents/Resources；开发模式: ./resources）。
func resourceApkDirs() []string {
	dirs := make([]string, 0, 4)
	seen := map[string]bool{}
	add := func(dir string) {
		cleaned := filepath.Clean(dir)
		if cleaned == "" || seen[cleaned] {
			return
		}
		seen[cleaned] = true
		dirs = append(dirs, cleaned)
	}
	if execDir := appInstallDir(); execDir != "" {
		add(filepath.Join(execDir, "resources"))
		if runtime.GOOS == "darwin" {
			// <App>.app/Contents/MacOS/<bin> → <App>.app/Contents/Resources
			add(filepath.Join(execDir, "..", "Resources"))
		}
	}
	if cwd, err := os.Getwd(); err == nil {
		add(filepath.Join(cwd, "resources"))
	}
	return dirs
}

// findResourceApk 在候选目录中查找内置 APK，返回实际路径与是否存在。
func findResourceApk(name string) (string, bool) {
	dirs := resourceApkDirs()
	for _, dir := range dirs {
		candidate := filepath.Join(dir, name)
		if st, err := os.Stat(candidate); err == nil && !st.IsDir() {
			return candidate, true
		}
	}
	if len(dirs) > 0 {
		return filepath.Join(dirs[0], name), false
	}
	return name, false
}

func (a *App) resourceApkPath(name string) (string, error) {
	if found, ok := findResourceApk(name); ok {
		return found, nil
	}
	tried := make([]string, 0, 3)
	for _, dir := range resourceApkDirs() {
		tried = append(tried, filepath.Join(dir, name))
	}
	if len(tried) == 0 {
		tried = append(tried, name)
	}
	msg := fmt.Sprintf("%s 文件不存在（已查找: %s）", name, strings.Join(tried, "、"))
	a.logf(logLevelError, "%s", msg)
	return "", errors.New(msg)
}

// InstallShizuku 安装 Shizuku
func (a *App) InstallShizuku() error {
	local, err := a.resourceApkPath("shizuku.apk")
	if err != nil {
		return err
	}
	return a.installApk(local, "/data/local/tmp/shizuku.apk")
}

// InstallNrfr 安装 Nrfr
func (a *App) InstallNrfr() error {
	local, err := a.resourceApkPath("nrfr.apk")
	if err != nil {
		return err
	}
	return a.installApk(local, "/data/local/tmp/nrfr.apk")
}

// shizukuServiceReady 检测 Shizuku 服务是否正在运行（兼容 Android 8~16 与 Shizuku v13.6+）
func (a *App) shizukuServiceReady() bool {
	dev, err := a.currentDevice()
	if err != nil {
		return false
	}
	// 优先检测 shizuku_server 进程（Android 14~16 最准确）
	if out, err := a.deviceShell(dev, "ps", "-A"); err == nil && strings.Contains(out, "shizuku_server") {
		return true
	}
	output, err := a.deviceShell(dev,
		"sh", "-c", "service list | grep -q shizuku && echo ready || echo waiting",
	)
	if err != nil {
		return false
	}
	return strings.Contains(output, "ready")
}

// StartShizuku 启动 Shizuku
func (a *App) StartShizuku() error {
	dev, err := a.currentDevice()
	if err != nil {
		return err
	}

	if a.shizukuServiceReady() {
		a.logf(logLevelInfo, "Shizuku 服务已在运行")
		return nil
	}

	// 先启动 Shizuku 应用以生成启动脚本
	if _, err := a.deviceShell(dev, "monkey", "-p", "moe.shizuku.privileged.api", "1"); err != nil {
		return fmt.Errorf("启动 shizuku 应用失败: %v", err)
	}
	time.Sleep(500 * time.Millisecond)

	// 兼容新旧 Shizuku 启动方式：
	// 1. 直接执行应用内置 libshizuku.so（v13.6+ 推荐）
	// 2. /sdcard/Android/data/.../start.sh
	// 3. /data/local/tmp/shizuku
	var candidates []string
	if pkgOut, err := a.deviceShell(dev, "pm", "path", "moe.shizuku.privileged.api"); err == nil {
		for _, line := range strings.Split(pkgOut, "\n") {
			line = strings.TrimSpace(strings.TrimPrefix(strings.TrimSpace(line), "package:"))
			if strings.HasSuffix(line, "base.apk") {
				libDir := path.Dir(line)
				candidates = append(candidates,
					fmt.Sprintf("'%s/lib/arm64/libshizuku.so'", libDir),
					fmt.Sprintf("'%s/lib/arm/libshizuku.so'", libDir),
				)
				break
			}
		}
	}
	candidates = append(candidates,
		"sh /sdcard/Android/data/moe.shizuku.privileged.api/start.sh",
		"sh /data/local/tmp/shizuku",
	)

	var lastErr error
	for _, script := range candidates {
		output, err := a.deviceShell(dev, "sh", "-c", script)
		if err == nil && !strings.Contains(strings.ToLower(output), "not found") &&
			!strings.Contains(strings.ToLower(output), "no such file") {
			if a.ctx != nil {
				wailsruntime.LogInfo(a.ctx, fmt.Sprintf("shizuku 启动输出: %s", output))
			}
			lastErr = nil
			break
		}
		if err != nil {
			lastErr = err
		} else {
			lastErr = fmt.Errorf("%s", strings.TrimSpace(output))
		}
	}
	if lastErr != nil && !a.shizukuServiceReady() {
		a.logf(logLevelError, "启动 Shizuku 服务失败: %v", lastErr)
		return fmt.Errorf("启动 shizuku 服务失败: %v", lastErr)
	}

	// 轮询等待服务就绪
	for i := 0; i < 12; i++ {
		if a.shizukuServiceReady() {
			a.logf(logLevelInfo, "Shizuku 服务已就绪")
			return nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	return fmt.Errorf("shizuku 服务启动超时,请在设备上确认授权弹窗")
}

// WindowMinimise 最小化窗口
func (a *App) WindowMinimise() {
	if a.ctx != nil {
		wailsruntime.WindowMinimise(a.ctx)
	}
}

// WindowMaximise 最大化窗口
func (a *App) WindowMaximise() {
	if a.ctx != nil {
		wailsruntime.WindowToggleMaximise(a.ctx)
	}
}

// WindowClose 关闭窗口
func (a *App) WindowClose() {
	a.killADBServer()
	if a.ctx != nil {
		wailsruntime.Quit(a.ctx)
	}
}

// StartNrfr 启动 Nrfr 应用
func (a *App) StartNrfr() error {
	dev, err := a.currentDevice()
	if err != nil {
		return err
	}

	if _, err := a.deviceShell(dev, "monkey", "-p", nrfrPackage, "1"); err != nil {
		return fmt.Errorf("启动 nrfr 失败: %v", err)
	}
	a.logf(logLevelInfo, "已请求在手机上启动 Nrfr")
	return nil
}

// GetAppVersion 获取已安装应用的版本号
func (a *App) GetAppVersion(packageName string) (string, error) {
	dev, err := a.currentDevice()
	if err != nil {
		return "", err
	}

	output, err := a.deviceShell(dev, "dumpsys", "package", packageName)
	if err != nil {
		return "", fmt.Errorf("获取版本号失败: %v", err)
	}

	for _, line := range strings.Split(output, "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "versionName=") {
			return strings.TrimSpace(strings.TrimPrefix(line, "versionName=")), nil
		}
	}
	return "", fmt.Errorf("解析版本号失败（可能未安装 %s）", packageName)
}

// CheckNrfrUpdate 检查 Nrfr 是否需要更新。
func (a *App) CheckNrfrUpdate() (bool, error) {
	if _, err := a.currentDevice(); err != nil {
		return false, err
	}

	installed, err := a.isPackageInstalled(nrfrPackage)
	if err != nil {
		return false, err
	}
	if !installed {
		return true, nil
	}

	currentVersion, err := a.GetAppVersion(nrfrPackage)
	if err != nil {
		return false, err
	}

	return compareVersions(currentVersion, resolvedAppVersion()) < 0, nil
}

// GetClientVersion 返回桌面工具自身版本,供前端"关于"展示
func (a *App) GetClientVersion() string {
	return resolvedAppVersion()
}
