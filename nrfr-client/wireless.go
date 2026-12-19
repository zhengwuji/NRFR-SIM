package main

import (
	"encoding/json"
	"errors"
	"fmt"
	"net"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"time"
)

const wirelessHistoryLimit = 5

// WirelessEndpoint 最近成功连接过的无线 ADB 地址。
type WirelessEndpoint struct {
	Address       string `json:"address"`
	LastConnected string `json:"lastConnected"`
}

type wirelessHistoryFile struct {
	Version int                `json:"version"`
	Recent  []WirelessEndpoint `json:"recent"`
}

// validateWirelessAddress 校验 "host:port" 形式的无线 ADB 地址。
// 要求端口为 1-65535 的数字，拒绝协议前缀、空白与缺失端口。
func validateWirelessAddress(address string) error {
	addr := strings.TrimSpace(address)
	if addr == "" {
		return errors.New("请输入设备 IP:端口（例如 192.168.1.5:5555）")
	}
	if strings.ContainsAny(addr, " \t\r\n") {
		return errors.New("地址中不能包含空格，格式应为 IP:端口（例如 192.168.1.5:5555）")
	}
	lower := strings.ToLower(addr)
	for _, scheme := range []string{"adb://", "http://", "https://", "tcp:"} {
		if strings.HasPrefix(lower, scheme) {
			return errors.New("只需填写 IP:端口，不需要 “" + scheme + "” 前缀（例如 192.168.1.5:5555）")
		}
	}

	var host, portStr string
	if strings.HasPrefix(addr, "[") {
		h, p, err := net.SplitHostPort(addr)
		if err != nil {
			return errors.New("IPv6 地址格式应为 [地址]:端口（例如 [fe80::1]:5555）")
		}
		host, portStr = h, p
	} else {
		idx := strings.LastIndexByte(addr, ':')
		if idx < 0 {
			return errors.New("缺少端口号，地址格式应为 IP:端口（例如 192.168.1.5:5555）")
		}
		if strings.Count(addr, ":") > 1 {
			return errors.New("IPv6 地址请使用 [地址]:端口 的形式")
		}
		host, portStr = addr[:idx], addr[idx+1:]
	}
	if strings.TrimSpace(host) == "" {
		return errors.New("缺少设备 IP 或主机名（例如 192.168.1.5:5555）")
	}
	for _, r := range host {
		if (r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9') ||
			r == '.' || r == '-' || r == '_' || r == ':' {
			continue
		}
		return errors.New("设备 IP/主机名包含非法字符，格式应为 IP:端口（例如 192.168.1.5:5555）")
	}
	// 纯数字和点组成的 host 必须是合法 IPv4，避免 "999.1.1.1" 这类地址被当主机名放过。
	if !strings.Contains(host, ":") && isDottedNumericHost(host) {
		ip := net.ParseIP(host)
		if ip == nil || ip.To4() == nil {
			return errors.New("IP 地址格式不正确，请检查" + host + "（例如 192.168.1.5:5555）")
		}
	}
	if portStr == "" {
		return errors.New("缺少端口号，地址格式应为 IP:端口（例如 192.168.1.5:5555）")
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || port < 1 || port > 65535 {
		return errors.New("端口号无效：必须是 1-65535 之间的数字（配对端口以手机「无线调试」弹窗为准）")
	}
	return nil
}

// isDottedNumericHost 判断 host 是否只由数字和点组成（看起来像 IPv4）。
func isDottedNumericHost(host string) bool {
	if host == "" {
		return false
	}
	hasDigit := false
	for _, r := range host {
		if r >= '0' && r <= '9' {
			hasDigit = true
			continue
		}
		if r != '.' {
			return false
		}
	}
	return hasDigit
}

// validatePairingCode 校验 6 位无线配对码。
func validatePairingCode(code string) error {
	c := strings.TrimSpace(code)
	if c == "" {
		return errors.New("请输入手机上显示的 6 位配对码")
	}
	if len(c) != 6 || !allDigits(c) {
		return errors.New("配对码应为 6 位数字（在手机「无线调试 → 使用配对码配对设备」中查看）")
	}
	return nil
}

func normalizeWirelessAddress(address string) string {
	return strings.TrimSpace(address)
}

// wirelessHistoryPath 返回无线 ADB 历史文件路径（位于用户配置目录，不写入仓库）。
func (a *App) wirelessHistoryPath() (string, error) {
	dir, err := a.userConfigDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, "wireless.json"), nil
}

// loadWirelessHistory 读取最近成功连接过的无线 ADB 地址。
func (a *App) loadWirelessHistory() ([]WirelessEndpoint, error) {
	path, err := a.wirelessHistoryPath()
	if err != nil {
		return nil, err
	}
	data, err := os.ReadFile(path)
	if err != nil {
		if os.IsNotExist(err) {
			return []WirelessEndpoint{}, nil
		}
		return nil, fmt.Errorf("读取无线 ADB 历史失败: %v", err)
	}
	var file wirelessHistoryFile
	if err := json.Unmarshal(data, &file); err != nil {
		// 历史文件损坏时不让整个功能失败，返回空历史并重置错误忽略
		return []WirelessEndpoint{}, nil
	}
	out := make([]WirelessEndpoint, 0, len(file.Recent))
	for _, e := range file.Recent {
		if strings.TrimSpace(e.Address) != "" {
			out = append(out, e)
		}
	}
	return out, nil
}

func (a *App) saveWirelessHistory(list []WirelessEndpoint) error {
	path, err := a.wirelessHistoryPath()
	if err != nil {
		return err
	}
	if err := os.MkdirAll(filepath.Dir(path), 0o700); err != nil {
		return fmt.Errorf("创建配置目录失败: %v", err)
	}
	file := wirelessHistoryFile{Version: 1, Recent: list}
	data, err := json.MarshalIndent(file, "", "  ")
	if err != nil {
		return err
	}
	if err := os.WriteFile(path, data, 0o600); err != nil {
		return fmt.Errorf("保存无线 ADB 历史失败: %v", err)
	}
	return nil
}

// rememberWirelessEndpoint 把成功连接的地址放到历史最前面并去重，最多保留 5 条。
func (a *App) rememberWirelessEndpoint(address string) error {
	addr := normalizeWirelessAddress(address)
	if addr == "" {
		return nil
	}
	if err := validateWirelessAddress(addr); err != nil {
		return err
	}
	list, _ := a.loadWirelessHistory()
	next := []WirelessEndpoint{{Address: addr, LastConnected: time.Now().Format(time.RFC3339)}}
	for _, e := range list {
		if strings.EqualFold(e.Address, addr) {
			continue
		}
		next = append(next, e)
		if len(next) >= wirelessHistoryLimit {
			break
		}
	}
	return a.saveWirelessHistory(next)
}

// forgetWirelessEndpoint 从历史中删除指定地址。
func (a *App) forgetWirelessEndpoint(address string) error {
	addr := normalizeWirelessAddress(address)
	list, err := a.loadWirelessHistory()
	if err != nil {
		return err
	}
	next := make([]WirelessEndpoint, 0, len(list))
	for _, e := range list {
		if strings.EqualFold(e.Address, addr) {
			continue
		}
		next = append(next, e)
	}
	return a.saveWirelessHistory(next)
}

// GetWirelessHistory 返回最近成功连接过的无线 ADB 地址（最新的在前）。
func (a *App) GetWirelessHistory() ([]WirelessEndpoint, error) {
	return a.loadWirelessHistory()
}

// ForgetWirelessEndpoint 删除一条无线 ADB 历史记录。
func (a *App) ForgetWirelessEndpoint(address string) error {
	return a.forgetWirelessEndpoint(address)
}

// wirelessErrorHint 将 adb pair / connect 的英文输出翻译成明确的中文排障提示。
func wirelessErrorHint(op, raw string) string {
	lower := strings.ToLower(raw)
	switch {
	case strings.Contains(lower, "wrong password") || strings.Contains(lower, "protocol fault") ||
		strings.Contains(lower, "invalid") || strings.Contains(lower, "failed") && strings.Contains(lower, "pair"):
		if op == "pair" {
			return "配对码错误或已过期：请在手机上重新打开「无线调试 → 使用配对码配对设备」，获取新的 6 位配对码后重试（配对码几分钟内有效）"
		}
		return "配对信息无效，请在手机上重新生成配对码和端口"
	case strings.Contains(lower, "refused") || strings.Contains(lower, "actively refused"):
		if op == "pair" {
			return "连接被拒绝：配对端口可能填错，或手机与电脑不在同一局域网。请注意配对端口与「无线调试」主界面显示的连接端口不同"
		}
		return "连接被拒绝：请确认手机已开启「无线调试」、IP:端口正确，且手机与电脑在同一局域网"
	case strings.Contains(lower, "timed out") || strings.Contains(lower, "timeout") || strings.Contains(lower, "i/o timeout"):
		return "连接超时：请确认手机与电脑在同一局域网、IP 地址正确，并检查路由器是否开启了 AP 隔离"
	case strings.Contains(lower, "no route to host") || strings.Contains(lower, "unreachable") || strings.Contains(lower, "network is unreachable"):
		return "无法到达该地址：请检查 IP 是否属于当前局域网，手机 Wi-Fi 是否开启"
	case strings.Contains(lower, "cannot resolve") || strings.Contains(lower, "unknown host") || strings.Contains(lower, "name or service not known"):
		return "地址解析失败：请填写手机「无线调试」中显示的 IP 地址（一般形如 192.168.x.x）"
	case strings.Contains(lower, "no such device") || strings.Contains(lower, "not found"):
		return "未找到设备：请确认地址和端口正确，且手机无线调试仍处于开启状态"
	case strings.Contains(lower, "already connected"):
		return "设备已连接，可以直接刷新设备列表选择它"
	default:
		if op == "pair" {
			return "无线配对失败：请确认配对地址/配对码来自手机「使用配对码配对设备」弹窗，且配对码未过期"
		}
		return "无线连接失败：请确认「无线调试」已开启、IP:端口正确（使用主界面显示的连接端口而非配对端口），配对与连接处于同一 Wi-Fi"
	}
}
