package main

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"runtime"
	"strconv"
	"strings"
	"time"

	"github.com/electricbubble/gadb"
	wailsruntime "github.com/wailsapp/wails/v2/pkg/runtime"
)

// 版本号由 CI 通过 -ldflags "-X main.appVersion=..." 注入,
// 与根目录 gradle.properties 的 APP_VERSION_NAME 保持同步。
var appVersion = "0.0.0"

// App struct
type App struct {
	ctx            context.Context
	adbClient      gadb.Client
	adbReady       bool
	selectedDevice *gadb.Device
	adbPath        string
	adbInitErr     string
	// weStartedADB 标记 adb server 是否由本程序启动,
	// 退出时只回收自己启动的 server,避免干扰用户其他 adb 会话。
	weStartedADB bool
}

// DeviceInfo 设备信息结构
type DeviceInfo struct {
	Serial  string `json:"serial"`
	State   string `json:"state"`
	Product string `json:"product"`
	Model   string `json:"model"`
}

// SimStatusInfo 手机端 SIM 卡实时诊断信息
type SimStatusInfo struct {
	Slot        int    `json:"slot"`
	SimIso      string `json:"simIso"`
	NetworkIso  string `json:"networkIso"`
	CarrierName string `json:"carrierName"`
	MccMnc      string `json:"mccMnc"`
	State       string `json:"state"`
}

// AppStatus 应用状态结构
type AppStatus struct {
	Shizuku bool `json:"shizuku"`
	Nrfr    struct {
		Installed  bool `json:"installed"`
		NeedUpdate bool `json:"needUpdate"`
	} `json:"nrfr"`
}

// NewApp creates a new App application struct
func NewApp() *App {
	return &App{}
}

// adbCmdTimeout 构造带超时控制的 adb 命令。
func (a *App) adbCmdTimeout(timeout time.Duration, args ...string) (*exec.Cmd, context.CancelFunc) {
	ctx, cancel := context.WithTimeout(context.Background(), timeout)
	cmd := exec.CommandContext(ctx, a.adbPath, args...)
	hideWindow(cmd)
	return cmd, cancel
}

func (a *App) resolveADBPath() string {
	execPath, err := os.Executable()
	if err == nil {
		execDir := filepath.Dir(execPath)
		bundled := filepath.Join(execDir, "platform-tools", "adb")
		if runtime.GOOS == "windows" {
			bundled = filepath.Join(execDir, "platform-tools", "adb.exe")
		}
		if _, statErr := os.Stat(bundled); statErr == nil {
			return bundled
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
	return "adb"
}

func (a *App) ensureADBClient() error {
	if a.adbReady {
		return nil
	}

	if a.adbPath == "" {
		a.adbPath = a.resolveADBPath()
	}

	// 先用 gadb socket 探测已有 adb server（避免干扰用户现有会话）
	probeClient, probeErr := gadb.NewClient()
	if probeErr == nil {
		if _, err := probeClient.ServerVersion(); err == nil {
			a.adbClient = probeClient
			a.adbReady = true
			a.adbInitErr = ""
			return nil
		}
	}

	startCmd, cancelStart := a.adbCmdTimeout(10*time.Second, "start-server")
	output, err := startCmd.CombinedOutput()
	cancelStart()
	if err != nil {
		a.adbInitErr = fmt.Sprintf("未找到或无法启动 ADB（%s）: %v %s", a.adbPath, err, strings.TrimSpace(string(output)))
		return fmt.Errorf("%s", a.adbInitErr)
	}
	a.weStartedADB = true

	client, err := gadb.NewClient()
	if err != nil {
		a.adbInitErr = fmt.Sprintf("连接 ADB 服务失败: %v", err)
		return fmt.Errorf("%s", a.adbInitErr)
	}
	a.adbClient = client
	a.adbReady = true
	a.adbInitErr = ""
	return nil
}

// startup is called when the app starts. The context is saved
func (a *App) startup(ctx context.Context) {
	a.ctx = ctx
	a.adbPath = a.resolveADBPath()
	if err := a.ensureADBClient(); err != nil {
		wailsruntime.LogError(ctx, err.Error())
	}
}

// shutdown is called when the app is closing
func (a *App) shutdown(ctx context.Context) {
	a.killADBServer()
}

// killADBServer 仅在 server 由本程序启动时关闭它
func (a *App) killADBServer() {
	if !a.weStartedADB || a.adbPath == "" {
		return
	}
	cmd, cancel := a.adbCmdTimeout(5*time.Second, "kill-server")
	defer cancel()
	if err := cmd.Run(); err != nil && a.ctx != nil {
		wailsruntime.LogError(a.ctx, fmt.Sprintf("关闭ADB服务器失败: %v", err))
	}
}

// GetDevices 获取已连接的设备列表
func (a *App) GetDevices() ([]DeviceInfo, error) {
	if err := a.ensureADBClient(); err != nil {
		return nil, err
	}

	devices, err := a.adbClient.DeviceList()
	if err != nil {
		if a.ctx != nil {
			wailsruntime.LogError(a.ctx, fmt.Sprintf("获取设备列表失败: %v", err))
		}
		return nil, fmt.Errorf("获取设备列表失败: %v", err)
	}

	var deviceInfos []DeviceInfo
	for _, device := range devices {
		state, _ := device.State()
		product, _ := device.Product()
		model, _ := device.Model()

		info := DeviceInfo{
			Serial:  device.Serial(),
			State:   string(state),
			Product: product,
			Model:   model,
		}
		deviceInfos = append(deviceInfos, info)
	}
	return deviceInfos, nil
}

// PairWirelessADB 无线调试配对（Android 11+）
func (a *App) PairWirelessADB(address, code string) (string, error) {
	address = strings.TrimSpace(address)
	code = strings.TrimSpace(code)
	if address == "" || code == "" {
		return "", fmt.Errorf("请输入配对地址（IP:端口）和 6 位配对码")
	}
	if err := a.ensureADBClient(); err != nil {
		return "", err
	}

	cmd, cancel := a.adbCmdTimeout(15*time.Second, "pair", address, code)
	defer cancel()
	out, err := cmd.CombinedOutput()
	text := strings.TrimSpace(string(out))
	if err != nil || strings.Contains(strings.ToLower(text), "failed") {
		return text, fmt.Errorf("无线配对失败: %s", text)
	}
	return text, nil
}

// ConnectWirelessADB 无线 ADB 连接
func (a *App) ConnectWirelessADB(address string) (string, error) {
	address = strings.TrimSpace(address)
	if address == "" {
		return "", fmt.Errorf("请输入设备 IP:端口")
	}
	if err := a.ensureADBClient(); err != nil {
		return "", err
	}

	cmd, cancel := a.adbCmdTimeout(10*time.Second, "connect", address)
	defer cancel()
	out, err := cmd.CombinedOutput()
	text := strings.TrimSpace(string(out))
	if err != nil || strings.Contains(strings.ToLower(text), "unable") || strings.Contains(strings.ToLower(text), "cannot") {
		return text, fmt.Errorf("无线连接失败: %s", text)
	}
	return text, nil
}

// SelectDevice 选择设备
func (a *App) SelectDevice(serial string) error {
	if err := a.ensureADBClient(); err != nil {
		return err
	}
	devices, err := a.adbClient.DeviceList()
	if err != nil {
		return fmt.Errorf("获取设备列表失败: %v", err)
	}

	for _, device := range devices {
		if device.Serial() == serial {
			d := device
			a.selectedDevice = &d
			return nil
		}
	}
	return fmt.Errorf("未找到设备: %s", serial)
}

// CheckApps 检查必要的应用是否已安装
func (a *App) CheckApps() AppStatus {
	var status AppStatus
	if a.selectedDevice == nil {
		return status
	}

	status.Shizuku, _ = a.isPackageInstalled("moe.shizuku.privileged.api")

	status.Nrfr.Installed, _ = a.isPackageInstalled("com.github.nrfr")
	if status.Nrfr.Installed {
		status.Nrfr.NeedUpdate, _ = a.CheckNrfrUpdate()
	}

	return status
}

// GetSimStatus 通过 ADB 读取手机当前 SIM 卡实时国家码与运营商状态
func (a *App) GetSimStatus() ([]SimStatusInfo, error) {
	if a.selectedDevice == nil {
		return nil, fmt.Errorf("未选择设备")
	}

	getProp := func(name string) []string {
		out, err := a.selectedDevice.RunShellCommand("getprop", name)
		if err != nil {
			return nil
		}
		trimmed := strings.TrimSpace(out)
		if trimmed == "" {
			return nil
		}
		parts := strings.Split(trimmed, ",")
		for i := range parts {
			parts[i] = strings.TrimSpace(parts[i])
		}
		return parts
	}

	simIso := getProp("gsm.sim.operator.iso-country")
	netIso := getProp("gsm.operator.iso-country")
	alpha := getProp("gsm.sim.operator.alpha")
	numeric := getProp("gsm.sim.operator.numeric")
	states := getProp("gsm.sim.state")

	count := len(states)
	if len(simIso) > count {
		count = len(simIso)
	}
	if len(alpha) > count {
		count = len(alpha)
	}

	pick := func(list []string, idx int) string {
		if idx < len(list) {
			return list[idx]
		}
		return ""
	}

	var result []SimStatusInfo
	for i := 0; i < count; i++ {
		st := pick(states, i)
		iso := strings.ToUpper(pick(simIso, i))
		carrier := pick(alpha, i)
		if st == "ABSENT" && iso == "" && carrier == "" {
			continue
		}
		result = append(result, SimStatusInfo{
			Slot:        i + 1,
			SimIso:      iso,
			NetworkIso:  strings.ToUpper(pick(netIso, i)),
			CarrierName: carrier,
			MccMnc:      pick(numeric, i),
			State:       st,
		})
	}
	return result, nil
}

// isPackageInstalled 检查包是否已安装
func (a *App) isPackageInstalled(packageName string) (bool, error) {
	if a.selectedDevice == nil {
		return false, fmt.Errorf("未选择设备")
	}
	output, err := a.selectedDevice.RunShellCommand("pm", "list", "packages", packageName)
	if err != nil {
		return false, err
	}
	return strings.Contains(output, "package:"+packageName), nil
}

// installApk 推送并安装 APK 到设备,成功后清理临时文件。
func (a *App) installApk(localPath, remotePath string) error {
	if a.selectedDevice == nil {
		return fmt.Errorf("未选择设备")
	}
	if _, err := os.Stat(localPath); err != nil {
		return fmt.Errorf("apk 文件不存在: %s", localPath)
	}

	file, err := os.Open(localPath)
	if err != nil {
		return fmt.Errorf("打开 APK 文件失败: %v", err)
	}
	defer file.Close()

	if err := a.selectedDevice.Push(file, remotePath, time.Now()); err != nil {
		return fmt.Errorf("推送 APK 文件失败: %v", err)
	}

	out, err := a.selectedDevice.RunShellCommand("pm", "install", "-r", remotePath)
	if err != nil || !strings.Contains(out, "Success") {
		return fmt.Errorf("安装失败: %v %s", err, strings.TrimSpace(out))
	}

	if _, err := a.selectedDevice.RunShellCommand("rm", remotePath); err != nil && a.ctx != nil {
		wailsruntime.LogWarning(a.ctx, fmt.Sprintf("清理临时文件失败: %v", err))
	}
	return nil
}

func (a *App) resourceApkPath(name string) (string, error) {
	execPath, err := os.Executable()
	if err != nil {
		return "", fmt.Errorf("获取执行路径失败: %v", err)
	}
	local := filepath.Join(filepath.Dir(execPath), "resources", name)
	if _, err := os.Stat(local); err != nil {
		return "", fmt.Errorf("%s 文件不存在: %s", name, local)
	}
	return local, nil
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
	if a.selectedDevice == nil {
		return false
	}
	// 优先检测 shizuku_server 进程（Android 14~16 最准确）
	if out, err := a.selectedDevice.RunShellCommand("ps", "-A"); err == nil && strings.Contains(out, "shizuku_server") {
		return true
	}
	output, err := a.selectedDevice.RunShellCommand(
		"sh", "-c", "service list | grep -q shizuku && echo ready || echo waiting",
	)
	if err != nil {
		return false
	}
	return strings.Contains(output, "ready")
}

// StartShizuku 启动 Shizuku
func (a *App) StartShizuku() error {
	if a.selectedDevice == nil {
		return fmt.Errorf("未选择设备")
	}

	if a.shizukuServiceReady() {
		return nil
	}

	// 先启动 Shizuku 应用以生成启动脚本
	if _, err := a.selectedDevice.RunShellCommand("monkey", "-p", "moe.shizuku.privileged.api", "1"); err != nil {
		return fmt.Errorf("启动 shizuku 应用失败: %v", err)
	}
	time.Sleep(500 * time.Millisecond)

	// 兼容新旧 Shizuku 启动方式：
	// 1. 直接执行应用内置 libshizuku.so（v13.6+ 推荐）
	// 2. /sdcard/Android/data/.../start.sh
	// 3. /data/local/tmp/shizuku
	var candidates []string
	if pkgOut, err := a.selectedDevice.RunShellCommand("pm", "path", "moe.shizuku.privileged.api"); err == nil {
		for _, line := range strings.Split(pkgOut, "\n") {
			line = strings.TrimSpace(strings.TrimPrefix(line, "package:"))
			if strings.HasSuffix(line, "base.apk") {
				libDir := filepath.ToSlash(filepath.Dir(line))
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
		output, err := a.selectedDevice.RunShellCommand("sh", "-c", script)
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
		return fmt.Errorf("启动 shizuku 服务失败: %v", lastErr)
	}

	// 轮询等待服务就绪
	for i := 0; i < 12; i++ {
		if a.shizukuServiceReady() {
			return nil
		}
		time.Sleep(500 * time.Millisecond)
	}
	return fmt.Errorf("shizuku 服务启动超时,请在设备上确认授权弹窗")
}

// WindowMinimise 最小化窗口
func (a *App) WindowMinimise() {
	wailsruntime.WindowMinimise(a.ctx)
}

// WindowMaximise 最大化窗口
func (a *App) WindowMaximise() {
	wailsruntime.WindowToggleMaximise(a.ctx)
}

// WindowClose 关闭窗口
func (a *App) WindowClose() {
	a.killADBServer()
	wailsruntime.Quit(a.ctx)
}

// StartNrfr 启动 Nrfr 应用
func (a *App) StartNrfr() error {
	if a.selectedDevice == nil {
		return fmt.Errorf("未选择设备")
	}

	if _, err := a.selectedDevice.RunShellCommand("monkey", "-p", "com.github.nrfr", "1"); err != nil {
		return fmt.Errorf("启动 nrfr 失败: %v", err)
	}
	return nil
}

// GetAppVersion 获取已安装应用的版本号
func (a *App) GetAppVersion(packageName string) (string, error) {
	if a.selectedDevice == nil {
		return "", fmt.Errorf("未选择设备")
	}

	output, err := a.selectedDevice.RunShellCommand("dumpsys", "package", packageName)
	if err != nil {
		return "", fmt.Errorf("获取版本号失败: %v", err)
	}

	for _, line := range strings.Split(output, "\n") {
		line = strings.TrimSpace(line)
		if strings.HasPrefix(line, "versionName=") {
			return strings.TrimPrefix(line, "versionName="), nil
		}
	}
	return "", fmt.Errorf("解析版本号失败")
}

// compareVersions 比较两个版本号,如果 v1 < v2 返回 -1,v1 = v2 返回 0,v1 > v2 返回 1
func compareVersions(v1, v2 string) int {
	v1 = strings.TrimPrefix(strings.SplitN(v1, "-", 2)[0], "v")
	v2 = strings.TrimPrefix(strings.SplitN(v2, "-", 2)[0], "v")

	parts1 := strings.Split(v1, ".")
	parts2 := strings.Split(v2, ".")

	for len(parts1) < 3 {
		parts1 = append(parts1, "0")
	}
	for len(parts2) < 3 {
		parts2 = append(parts2, "0")
	}

	for i := 0; i < 3; i++ {
		num1, _ := strconv.Atoi(parts1[i])
		num2, _ := strconv.Atoi(parts2[i])

		if num1 < num2 {
			return -1
		}
		if num1 > num2 {
			return 1
		}
	}

	return 0
}

// CheckNrfrUpdate 检查 Nrfr 是否需要更新。
func (a *App) CheckNrfrUpdate() (bool, error) {
	if a.selectedDevice == nil {
		return false, fmt.Errorf("未选择设备")
	}

	installed, err := a.isPackageInstalled("com.github.nrfr")
	if err != nil {
		return false, err
	}
	if !installed {
		return true, nil
	}

	currentVersion, err := a.GetAppVersion("com.github.nrfr")
	if err != nil {
		return false, err
	}

	return compareVersions(currentVersion, appVersion) < 0, nil
}

// GetClientVersion 返回桌面工具自身版本,供前端"关于"展示
func (a *App) GetClientVersion() string {
	return appVersion
}
