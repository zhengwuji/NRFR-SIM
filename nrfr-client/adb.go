package main

import (
	"errors"
	"net"
	"os"
	"strconv"
	"strings"

	"github.com/electricbubble/gadb"
)

// gadbDevice 是 gadb.Device 的别名，便于在测试中替换/封装。
type gadbDevice = gadb.Device

const defaultADBServerPort = 5037

// adbEndpoint 描述当前要连接的 ADB server 地址。
type adbEndpoint struct {
	Host   string
	Port   int
	Source string
}

func (e adbEndpoint) String() string {
	return net.JoinHostPort(e.Host, strconv.Itoa(e.Port))
}

// resolveADBEndpoint 解析 ADB server 地址：
//  1. ADB_SERVER_SOCKET（如 tcp:127.0.0.1:5038）—— 与官方 adb 客户端保持一致；
//  2. ANDROID_ADB_SERVER_PORT（端口覆盖）；
//  3. 默认 127.0.0.1:5037。
func resolveADBEndpoint() adbEndpoint {
	if socket := strings.TrimSpace(os.Getenv("ADB_SERVER_SOCKET")); socket != "" {
		if host, port, ok := parseADBServerSocket(socket); ok {
			return adbEndpoint{Host: host, Port: port, Source: "ADB_SERVER_SOCKET"}
		}
	}
	if p := strings.TrimSpace(os.Getenv("ANDROID_ADB_SERVER_PORT")); p != "" {
		if port, err := strconv.Atoi(p); err == nil && port > 0 && port < 65536 {
			return adbEndpoint{Host: "127.0.0.1", Port: port, Source: "ANDROID_ADB_SERVER_PORT"}
		}
	}
	return adbEndpoint{Host: "127.0.0.1", Port: defaultADBServerPort, Source: "default"}
}

// parseADBServerSocket 解析 ADB_SERVER_SOCKET 中的 tcp: 形式，如
// "tcp:localhost:5037"、"tcp:127.0.0.1:5037"、"tcp:[::1]:5037"、"tcp:5037"。
// local:/localabstract: 等 Unix socket 形式返回 false（由调用方回退默认端口）。
func parseADBServerSocket(socket string) (string, int, bool) {
	s := strings.TrimSpace(socket)
	if len(s) < 4 || !strings.EqualFold(s[:4], "tcp:") {
		return "", 0, false
	}
	rest := s[4:]
	if host, portStr, err := net.SplitHostPort(rest); err == nil {
		port, perr := strconv.Atoi(portStr)
		if perr != nil || port <= 0 || port >= 65536 {
			return "", 0, false
		}
		if host == "" {
			host = "127.0.0.1"
		}
		return host, port, true
	}
	// 允许 "tcp:5037"（仅端口）
	if port, err := strconv.Atoi(rest); err == nil && port > 0 && port < 65536 {
		return "127.0.0.1", port, true
	}
	return "", 0, false
}

// adbConnectionHints 用于识别 ADB 服务崩溃/连接断开类错误。
// 命中后调用方会重置 adbReady 并允许下一次操作自动重建连接。
var adbConnectionHints = []string{
	"daemon",
	"cannot connect",
	"no connection could be made",
	"connection refused",
	"actively refused",
	"connection reset",
	"forcibly closed",
	"broken pipe",
	"protocol fault",
	"server didn't ack",
	"adb server",
	"was killed",
	"failed to start",
	"dial tcp",
	"connectex",
	"i/o timeout",
}

// isADBConnectionError 判断错误文本是否属于 ADB 服务/连接层故障。
// 注意：device offline / device unauthorized 属于设备层状态，不触发重置。
func isADBConnectionError(text string) bool {
	lower := strings.ToLower(text)
	for _, hint := range adbConnectionHints {
		if strings.Contains(lower, hint) {
			return true
		}
	}
	return false
}

// adbMetaKeys 是 `adb devices -l` 输出中已知的 key:value 元数据键。
var adbMetaKeys = map[string]bool{
	"product":      true,
	"model":        true,
	"device":       true,
	"transport_id": true,
	"usb":          true,
}

func splitAdbMetaToken(tok string) (string, string, bool) {
	idx := strings.IndexByte(tok, ':')
	if idx <= 0 || idx == len(tok)-1 {
		return "", "", false
	}
	key := tok[:idx]
	if !adbMetaKeys[key] {
		return "", "", false
	}
	return key, tok[idx+1:], true
}

// parseAdbDevicesOutput 解析 `adb devices -l` 的输出为设备列表。
// 支持 device / unauthorized / offline / recovery / no permissions 等状态、
// 空行、守护进程提示行，以及包含空格的元数据值（如 "model:Pixel 7"）。
func parseAdbDevicesOutput(output string) []DeviceInfo {
	devices := make([]DeviceInfo, 0)
	for _, raw := range strings.Split(output, "\n") {
		line := strings.TrimSpace(strings.TrimSuffix(raw, "\r"))
		if line == "" {
			continue
		}
		lowerLine := strings.ToLower(line)
		if strings.HasPrefix(lowerLine, "list of devices") ||
			strings.HasPrefix(line, "*") ||
			strings.HasPrefix(lowerLine, "adb ") ||
			strings.HasPrefix(lowerLine, "adb:") ||
			strings.HasPrefix(lowerLine, "error") ||
			strings.HasPrefix(lowerLine, "failed") ||
			strings.HasPrefix(lowerLine, "warning") ||
			strings.Contains(lowerLine, "daemon") ||
			strings.Contains(lowerLine, "server version") {
			continue
		}

		fields := strings.Fields(line)
		if len(fields) < 2 {
			continue
		}
		// 过滤明显的说明性行（不是 serial + state 结构）
		if !looksLikeAdbSerial(fields[0]) {
			continue
		}

		serial := fields[0]
		state := fields[1]
		rest := fields[2:]

		// `adb devices -l` 在 Linux 权限不足时输出：
		// "???????????? no permissions (user in plugdev group; ...); see [http://...] usb:1-1 transport_id:1"
		if state == "no" && len(rest) > 0 && rest[0] == "permissions" {
			state = "no permissions"
		}

		info := DeviceInfo{Serial: serial, State: state}
		lastKey := ""
		for _, tok := range rest {
			if key, val, ok := splitAdbMetaToken(tok); ok {
				lastKey = key
				applyAdbMeta(&info, key, val)
				continue
			}
			if lastKey != "" && (lastKey == "product" || lastKey == "model" || lastKey == "device") {
				appendAdbMeta(&info, lastKey, tok)
			}
		}
		devices = append(devices, info)
	}
	return devices
}

func looksLikeAdbSerial(s string) bool {
	if s == "" || strings.ContainsAny(s, "[]()") {
		return false
	}
	// 常见 serial：序列号、IP:端口、emulator-5554、????????????
	for i := 0; i < len(s); i++ {
		c := s[i]
		if (c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') ||
			c == ':' || c == '-' || c == '_' || c == '.' || c == '?' {
			continue
		}
		return false
	}
	return true
}

func applyAdbMeta(info *DeviceInfo, key, val string) {
	switch key {
	case "product":
		info.Product = val
	case "model":
		info.Model = val
	case "device":
		if info.Product == "" {
			info.Product = val
		}
	}
}

func appendAdbMeta(info *DeviceInfo, key, tok string) {
	switch key {
	case "product":
		info.Product = info.Product + " " + tok
	case "model":
		info.Model = info.Model + " " + tok
	case "device":
		if info.Product == "" {
			info.Product = tok
		}
	}
}

// packageInstalledInOutput 在 `pm list packages` 输出中做逐行精确匹配。
// 旧实现用 strings.Contains("package:"+name)，会把 "com.github.nrfr.helper"
// 误判成已安装 "com.github.nrfr"。这里严格比较整行，并识别命令报错。
func packageInstalledInOutput(output, packageName string) (bool, error) {
	target := "package:" + packageName
	var firstErr string
	for _, line := range strings.Split(output, "\n") {
		trimmed := strings.TrimSpace(strings.TrimSuffix(line, "\r"))
		if trimmed == "" {
			continue
		}
		if trimmed == target {
			return true, nil
		}
		lower := strings.ToLower(trimmed)
		if strings.HasPrefix(lower, "error") ||
			strings.Contains(lower, "exception") ||
			strings.Contains(lower, "can't find service") ||
			strings.Contains(lower, "could not") {
			if firstErr == "" {
				firstErr = trimmed
			}
		}
	}
	if firstErr != "" {
		return false, errors.New(firstErr)
	}
	return false, nil
}

// deviceStateHint 把 adb 设备状态翻译成中文引导语。
func deviceStateHint(state string) string {
	switch strings.ToLower(strings.TrimSpace(state)) {
	case "device":
		return "设备在线，可以继续"
	case "unauthorized":
		return "未授权：请在手机上点击“允许 USB 调试”后重试"
	case "offline":
		return "设备已离线，请重插 USB 或重新连接无线 ADB"
	case "authorizing":
		return "正在等待授权，请在手机上确认 USB 调试授权"
	case "connecting":
		return "正在连接设备，请稍候"
	case "no permissions":
		return "当前用户没有 USB 设备访问权限，请检查驱动或 udev 规则"
	case "recovery":
		return "设备处于 Recovery 模式，请正常开机后重试"
	case "sideload":
		return "设备处于 Sideload 模式，请正常开机后重试"
	case "bootloader":
		return "设备处于 Bootloader 模式，请正常开机后重试"
	case "host":
		return "设备处于 Host 模式，请切换为 USB 调试模式"
	default:
		return "设备状态异常（" + state + "），请重插 USB 或重新连接后重试"
	}
}

// deviceStateError 构造带中文引导的设备不可用错误。
func deviceStateError(serial, state string) error {
	return errors.New("设备 " + serial + " 当前不可用：" + deviceStateHint(state))
}
