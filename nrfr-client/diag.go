package main

import (
	"context"
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"regexp"
	"runtime"
	"strings"
	"sync"
	"time"

	wailsruntime "github.com/wailsapp/wails/v2/pkg/runtime"
)

// wailsSaveFileDialog 封装保存对话框，便于统一过滤器和测试替换。
func wailsSaveFileDialog(ctx context.Context, title, defaultName, filterName, pattern string) (string, error) {
	if ctx == nil {
		return "", fmt.Errorf("应用尚未初始化，无法打开保存对话框")
	}
	return wailsruntime.SaveFileDialog(ctx, wailsruntime.SaveDialogOptions{
		Title:                title,
		DefaultFilename:      defaultName,
		CanCreateDirectories: true,
		Filters: []wailsruntime.FileFilter{
			{DisplayName: filterName, Pattern: pattern},
		},
	})
}

// wailsOpenFileDialog 封装打开对话框，便于统一过滤器和测试替换。
func wailsOpenFileDialog(ctx context.Context, title, filterName, pattern string) (string, error) {
	if ctx == nil {
		return "", fmt.Errorf("应用尚未初始化，无法打开打开对话框")
	}
	return wailsruntime.OpenFileDialog(ctx, wailsruntime.OpenDialogOptions{
		Title: title,
		Filters: []wailsruntime.FileFilter{
			{DisplayName: filterName, Pattern: pattern},
		},
	})
}

const (
	defaultLogCapacity = 500
	logLevelDebug      = "debug"
	logLevelInfo       = "info"
	logLevelWarn       = "warn"
	logLevelError      = "error"
)

// LogEntry 诊断日志条目（自动脱敏后保存）。
type LogEntry struct {
	Time    string `json:"time"`
	Level   string `json:"level"`
	Message string `json:"message"`
}

// ringBuffer 固定容量的循环日志缓冲，超出容量时丢弃最旧条目。
type ringBuffer struct {
	mu       sync.Mutex
	capacity int
	entries  []LogEntry
	start    int // 环形缓冲中下一条写入位置
	full     bool
}

func newRingBuffer(capacity int) *ringBuffer {
	if capacity <= 0 {
		capacity = defaultLogCapacity
	}
	return &ringBuffer{capacity: capacity, entries: make([]LogEntry, 0, capacity)}
}

func (b *ringBuffer) add(level, message string) {
	b.mu.Lock()
	defer b.mu.Unlock()
	entry := LogEntry{
		Time:    time.Now().Format("2006-01-02 15:04:05"),
		Level:   level,
		Message: redactSensitive(message),
	}
	if len(b.entries) < b.capacity {
		b.entries = append(b.entries, entry)
		return
	}
	b.entries[b.start] = entry
	b.start = (b.start + 1) % b.capacity
	b.full = true
}

// snapshot 返回按时间从旧到新的日志副本。
func (b *ringBuffer) snapshot() []LogEntry {
	b.mu.Lock()
	defer b.mu.Unlock()
	out := make([]LogEntry, 0, len(b.entries))
	if !b.full || b.start == 0 {
		out = append(out, b.entries...)
		return out
	}
	out = append(out, b.entries[b.start:]...)
	out = append(out, b.entries[:b.start]...)
	return out
}

func (b *ringBuffer) format() string {
	entries := b.snapshot()
	var sb strings.Builder
	for _, e := range entries {
		sb.WriteString(e.Time)
		sb.WriteString(" [")
		sb.WriteString(strings.ToUpper(e.Level))
		sb.WriteString("] ")
		sb.WriteString(e.Message)
		sb.WriteString("\n")
	}
	return sb.String()
}

var (
	rePairCode    = regexp.MustCompile(`(?i)(\bpair\s+\S+\s+)\d{4,8}\b`)
	reKVSecret    = regexp.MustCompile(`(?i)\b(password|passwd|pwd|token|secret|apikey|api_key|authorization|cookie|pairing[_-]?code|pair[_-]?code)\b(\s*[:=]\s*|\s+)([^\s,;]+)`)
	reFlagSecret  = regexp.MustCompile(`(?i)(--(?:es|ei|el|ef|eu|eia|ela|efa|esa)\s+(?:[a-z0-9_-]*(?:code|password|passwd|token|secret|key|pwd|cookie)[a-z0-9_-]*)\s+)(\S+)`)
	reBearer      = regexp.MustCompile(`(?i)\bBearer\s+[A-Za-z0-9._\-]+`)
	reEmail       = regexp.MustCompile(`[A-Za-z0-9._%+\-]+@[A-Za-z0-9.\-]+\.[A-Za-z]{2,}`)
	reLongHex     = regexp.MustCompile(`\b[A-Fa-f0-9]{32,}\b`)
	reLongBase64  = regexp.MustCompile(`\b[A-Za-z0-9+/_\-]{40,}={0,2}\b`)
	reWindowsUser = regexp.MustCompile(`(?i)([A-Za-z]:\\Users\\)[^\\\s]+`)
	reHomeUser    = regexp.MustCompile(`(/home/|/Users/)[^/\s]+`)
	reCNSecret    = regexp.MustCompile(`((?:配对码|验证码|密码|密钥|授权码|令牌)\s*[:：]?\s*)[^\s,，;；]+`)
)

// redactSensitive 对日志文本做脱敏处理：配对码、口令/token、Bearer、邮箱、
// 长十六进制/Base64 凭证，以及用户目录中的用户名。保留 IP、端口和错误原因，
// 便于定位问题。
func redactSensitive(text string) string {
	if text == "" {
		return text
	}
	out := rePairCode.ReplaceAllString(text, "${1}******")
	out = reFlagSecret.ReplaceAllString(out, "${1}***")
	out = reKVSecret.ReplaceAllStringFunc(out, func(m string) string {
		// 保留 "adb pair <addr> ******" 之类已被上面规则处理的内容
		if strings.Contains(m, "******") || strings.Contains(m, "***") {
			return m
		}
		// 拆分 key 与 value，保留原分隔符
		if idx := strings.IndexAny(m, ":="); idx > 0 {
			return m[:idx+1] + "***"
		}
		fields := strings.Fields(m)
		if len(fields) >= 2 {
			return strings.Join(fields[:len(fields)-1], " ") + " ***"
		}
		return "***"
	})
	out = reBearer.ReplaceAllString(out, "Bearer ***")
	out = reCNSecret.ReplaceAllString(out, "${1}***")
	out = reEmail.ReplaceAllString(out, "***@***")
	out = reWindowsUser.ReplaceAllString(out, "${1}***")
	out = reHomeUser.ReplaceAllString(out, "${1}***")
	out = reLongHex.ReplaceAllString(out, "***")
	out = reLongBase64.ReplaceAllString(out, "***")
	return out
}

// summarizeOutput 压缩命令输出为单行摘要，供日志记录。
func summarizeOutput(out string, err error) string {
	s := strings.TrimSpace(out)
	s = strings.ReplaceAll(s, "\r", "")
	s = strings.Join(strings.Fields(s), " ")
	if len(s) > 240 {
		s = s[:240] + "…"
	}
	if err != nil {
		if s == "" {
			return err.Error()
		}
		return fmt.Sprintf("%s (err: %v)", s, err)
	}
	return s
}

// logger 懒初始化环形日志缓冲（测试中零值 App 也可安全使用）。
func (a *App) logger() *ringBuffer {
	a.logMu.Lock()
	if a.logs == nil {
		a.logs = newRingBuffer(defaultLogCapacity)
	}
	buf := a.logs
	a.logMu.Unlock()
	return buf
}

// logf 记录一条脱敏后的诊断日志。
func (a *App) logf(level, format string, args ...interface{}) {
	a.logger().add(level, fmt.Sprintf(format, args...))
}

// summarizeADBArgs 生成 ADB 参数的命令摘要，配对码等敏感字段永不落日志。
func summarizeADBArgs(args []string) string {
	if len(args) == 0 {
		return ""
	}
	parts := make([]string, 0, len(args))
	switch strings.ToLower(args[0]) {
	case "pair":
		parts = append(parts, "pair")
		if len(args) >= 2 {
			parts = append(parts, args[1])
		}
		if len(args) >= 3 {
			parts = append(parts, "******")
		}
		return strings.Join(parts, " ")
	}
	if args[0] == "connect" {
		return "connect " + strings.Join(args[1:], " ")
	}
	for _, s := range args {
		if len(s) > 120 {
			s = s[:120] + "…"
		}
		parts = append(parts, s)
	}
	return redactSensitive(strings.Join(parts, " "))
}

// logDeviceChanges 只记录设备状态变化，避免 2s 轮询刷屏。
func (a *App) logDeviceChanges(devices []DeviceInfo) {
	buf := a.logger()
	msgs := make([]string, 0, 4)
	a.logMu.Lock()
	if a.lastDeviceStates == nil {
		a.lastDeviceStates = make(map[string]string)
	}
	seen := make(map[string]bool, len(devices))
	for _, d := range devices {
		seen[d.Serial] = true
		if prev, ok := a.lastDeviceStates[d.Serial]; !ok {
			msgs = append(msgs, fmt.Sprintf("发现设备 %s，状态 %s", d.Serial, d.State))
		} else if prev != d.State {
			msgs = append(msgs, fmt.Sprintf("设备 %s 状态变化 %s -> %s", d.Serial, prev, d.State))
		}
		a.lastDeviceStates[d.Serial] = d.State
	}
	for serial, prev := range a.lastDeviceStates {
		if !seen[serial] {
			msgs = append(msgs, fmt.Sprintf("设备 %s（原状态 %s）已断开", serial, prev))
			delete(a.lastDeviceStates, serial)
		}
	}
	a.logMu.Unlock()
	for _, m := range msgs {
		buf.add(logLevelInfo, m)
	}
}

// GetDiagnosticLog 返回脱敏后的诊断日志条目（前端「诊断/日志」入口使用）。
func (a *App) GetDiagnosticLog() []LogEntry {
	return a.logger().snapshot()
}

// GetDiagnosticLogText 返回可直接复制/导出的纯文本诊断日志。
func (a *App) GetDiagnosticLogText() string {
	var header strings.Builder
	header.WriteString("Nrfr Client 诊断日志\n")
	header.WriteString(fmt.Sprintf("客户端版本: %s\n", resolvedAppVersion()))
	header.WriteString(fmt.Sprintf("系统: %s/%s\n", runtime.GOOS, runtime.GOARCH))
	header.WriteString(fmt.Sprintf("ADB 路径: %s\n", a.resolveADBPath()))
	header.WriteString(fmt.Sprintf("ADB server: %s（来源: %s）\n", resolveADBEndpoint().String(), resolveADBEndpoint().Source))
	header.WriteString(fmt.Sprintf("导出时间: %s\n", time.Now().Format("2006-01-02 15:04:05")))
	header.WriteString("----------------------------------------\n")
	header.WriteString(a.logger().format())
	return redactSensitive(header.String())
}

// CopyDiagnosticLog 把诊断日志写入系统剪贴板。
func (a *App) CopyDiagnosticLog() error {
	if a.ctx == nil {
		return fmt.Errorf("当前不在桌面运行环境中，无法写入剪贴板")
	}
	if err := wailsruntime.ClipboardSetText(a.ctx, a.GetDiagnosticLogText()); err != nil {
		a.logf(logLevelError, "复制诊断日志失败: %v", err)
		return fmt.Errorf("复制诊断日志失败: %v", err)
	}
	return nil
}

// ExportDiagnosticLog 通过系统保存对话框导出诊断日志，返回最终保存路径。
// 用户取消对话框时返回空字符串和 nil 错误。
func (a *App) ExportDiagnosticLog() (string, error) {
	if a.ctx == nil {
		return "", fmt.Errorf("当前不在桌面运行环境中，无法打开保存对话框")
	}
	defaultName := fmt.Sprintf("nrfr-client-diagnostics-%s.log", time.Now().Format("20060102-150405"))
	target, err := wailsruntime.SaveFileDialog(a.ctx, wailsruntime.SaveDialogOptions{
		Title:                "导出诊断日志",
		DefaultFilename:      defaultName,
		CanCreateDirectories: true,
		Filters: []wailsruntime.FileFilter{
			{DisplayName: "日志文件 (*.log)", Pattern: "*.log"},
			{DisplayName: "文本文件 (*.txt)", Pattern: "*.txt"},
		},
	})
	if err != nil {
		a.logf(logLevelError, "打开日志保存对话框失败: %v", err)
		return "", fmt.Errorf("打开保存对话框失败: %v", err)
	}
	target = strings.TrimSpace(target)
	if target == "" {
		return "", nil // 用户取消
	}
	if err := os.WriteFile(target, []byte(a.GetDiagnosticLogText()), 0o644); err != nil {
		a.logf(logLevelError, "写入诊断日志失败: %v", err)
		return "", fmt.Errorf("写入诊断日志失败: %v", err)
	}
	a.logf(logLevelInfo, "已导出诊断日志: %s", target)
	return target, nil
}

// ResourceStatus 内置资源文件检查结果。
type ResourceStatus struct {
	Name   string `json:"name"`
	Path   string `json:"path"`
	Exists bool   `json:"exists"`
}

// EnvironmentCheck 客户端环境自检结果。
type EnvironmentCheck struct {
	ClientVersion    string           `json:"clientVersion"`
	OS               string           `json:"os"`
	Arch             string           `json:"arch"`
	ADBPath          string           `json:"adbPath"`
	ADBAvailable     bool             `json:"adbAvailable"`
	ADBVersion       string           `json:"adbVersion"`
	ADBServerAddress string           `json:"adbServerAddress"`
	ADBServerVersion int              `json:"adbServerVersion"`
	ADBError         string           `json:"adbError"`
	Resources        []ResourceStatus `json:"resources"`
	ResourcesDir     string           `json:"resourcesDir"`
	DeviceSelected   bool             `json:"deviceSelected"`
	DeviceSerial     string           `json:"deviceSerial"`
	DeviceState      string           `json:"deviceState"`
	DeviceConnected  bool             `json:"deviceConnected"`
	ShizukuInstalled bool             `json:"shizukuInstalled"`
	ShizukuRunning   bool             `json:"shizukuRunning"`
	ShizukuError     string           `json:"shizukuError"`
	NrfrInstalled    bool             `json:"nrfrInstalled"`
	NrfrVersion      string           `json:"nrfrVersion"`
	NrfrError        string           `json:"nrfrError"`
	ConfigDir        string           `json:"configDir"`
	GeneratedAt      string           `json:"generatedAt"`
}

// CheckEnvironment 客户端自检：ADB 可用性/版本、内置资源 APK、设备连接、
// Shizuku 运行状态与 Nrfr 版本。不会因为某一项失败而中止其余检查。
func (a *App) CheckEnvironment() EnvironmentCheck {
	env := EnvironmentCheck{
		ClientVersion: resolvedAppVersion(),
		OS:            runtime.GOOS,
		Arch:          runtime.GOARCH,
		GeneratedAt:   time.Now().Format("2006-01-02 15:04:05"),
	}

	// ADB 路径与二进制可用性
	adbPath := a.resolveADBPath()
	if a.adbPath != "" {
		adbPath = a.adbPath
	}
	env.ADBPath = adbPath
	if verOut, err := a.runADBCLI(5*time.Second, "version"); err == nil {
		env.ADBAvailable = true
		env.ADBVersion = firstNonEmptyLine(verOut)
	} else {
		env.ADBError = fmt.Sprintf("ADB 不可用: %s", summarizeOutput(verOut, err))
	}

	ep := resolveADBEndpoint()
	env.ADBServerAddress = ep.String()
	if err := a.ensureADBClient(); err != nil {
		if env.ADBError == "" {
			env.ADBError = err.Error()
		}
	} else {
		a.adbMu.Lock()
		client, ready := a.adbClient, a.adbReady
		a.adbMu.Unlock()
		if ready {
			if v, err := client.ServerVersion(); err == nil {
				env.ADBServerVersion = v
			}
		}
	}

	// 内置资源 APK
	names := []string{"shizuku.apk", "nrfr.apk"}
	for _, name := range names {
		path, exists := findResourceApk(name)
		env.Resources = append(env.Resources, ResourceStatus{Name: name, Path: path, Exists: exists})
		if exists && env.ResourcesDir == "" {
			env.ResourcesDir = filepath.Dir(path)
		}
	}

	// 配置目录
	if dir, err := a.userConfigDir(); err == nil {
		env.ConfigDir = dir
	}

	// 设备状态
	if devices, err := a.GetDevices(); err == nil {
		serial := a.currentSerial()
		env.DeviceSelected = serial != ""
		env.DeviceSerial = serial
		for _, d := range devices {
			if serial != "" && d.Serial == serial {
				env.DeviceState = d.State
				env.DeviceConnected = d.State == "device"
			}
		}
		if !env.DeviceSelected {
			for _, d := range devices {
				if d.State == "device" {
					env.DeviceSerial = d.Serial
					env.DeviceState = d.State
					env.DeviceConnected = true
					break
				}
			}
		}
	} else {
		env.ADBError = joinNonEmpty("；", env.ADBError, "获取设备列表失败: "+err.Error())
	}

	// 已选且在线设备上的 Shizuku / Nrfr
	if a.currentSerial() != "" && env.DeviceConnected {
		if installed, err := a.isPackageInstalled("moe.shizuku.privileged.api"); err != nil {
			env.ShizukuError = err.Error()
		} else {
			env.ShizukuInstalled = installed
			if installed {
				env.ShizukuRunning = a.shizukuServiceReady()
			}
		}
		if installed, err := a.isPackageInstalled(nrfrPackage); err != nil {
			env.NrfrError = err.Error()
		} else {
			env.NrfrInstalled = installed
			if installed {
				if v, err := a.GetAppVersion(nrfrPackage); err != nil {
					env.NrfrError = err.Error()
				} else {
					env.NrfrVersion = v
				}
			}
		}
	}

	return env
}

func firstNonEmptyLine(text string) string {
	for _, line := range strings.Split(text, "\n") {
		line = strings.TrimSpace(line)
		if line != "" {
			return line
		}
	}
	return ""
}

func joinNonEmpty(sep string, parts ...string) string {
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if strings.TrimSpace(p) != "" {
			out = append(out, p)
		}
	}
	return strings.Join(out, sep)
}

// runADBCLI 执行一条 adb CLI 命令并返回合并输出。
func (a *App) runADBCLI(timeout time.Duration, args ...string) (string, error) {
	path := a.adbPath
	if path == "" {
		path = a.resolveADBPath()
	}
	cmd := exec.Command(path, args...)
	hideWindow(cmd)
	done := make(chan struct{})
	var out []byte
	var err error
	go func() {
		out, err = cmd.CombinedOutput()
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(timeout):
		_ = cmd.Process.Kill()
		<-done
		return strings.TrimSpace(string(out)), fmt.Errorf("adb %s 执行超时（%s）", strings.Join(args, " "), timeout)
	}
	return strings.TrimSpace(string(out)), err
}
