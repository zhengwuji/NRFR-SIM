package main

import (
	"bytes"
	"encoding/json"
	"errors"
	"fmt"
	"os"
	"path/filepath"
	"regexp"
	"strconv"
	"strings"
	"time"
)

const (
	nrfrPackage = "com.github.nrfr"

	// 手机端自动化广播契约（Nrfr 1.3.0+，需在手机端设置中开启「外部自动化控制」）：
	//
	//   APPLY_COUNTRY:
	//     adb shell am broadcast -a com.github.nrfr.action.APPLY_COUNTRY -p com.github.nrfr --es country JP
	//     adb shell am broadcast -a com.github.nrfr.action.APPLY_COUNTRY -p com.github.nrfr --ez restore true
	//     返回 setResultCode(1) 成功；2 参数错误；3 执行失败（无 Shizuku/无权限）；4 自动化开关未开启。
	//   IMPORT_PROFILES:
	//     adb shell am broadcast -a com.github.nrfr.action.IMPORT_PROFILES -p com.github.nrfr --es path /data/local/tmp/nrfr-profiles.json
	//     返回 result=1 表示已导入。
	//   EXPORT_PROFILES:
	//     adb shell am broadcast -a com.github.nrfr.action.EXPORT_PROFILES -p com.github.nrfr --es path /sdcard/nrfr-profiles.json
	//     返回 result=1 表示已写出方案文件。
	//
	// 客户端在发送广播前会先用 `cmd package query-receivers`（失败时回退 dumpsys package）
	// 确认 receiver 确实存在；只有 am broadcast 输出 "Broadcast completed: result=1" 才算成功，
	// 绝不把“没有接收器/未响应”当成成功。
	nrfrActionApplyCountry   = "com.github.nrfr.action.APPLY_COUNTRY"
	nrfrActionImportProfiles = "com.github.nrfr.action.IMPORT_PROFILES"
	nrfrActionExportProfiles = "com.github.nrfr.action.EXPORT_PROFILES"

	broadcastResultOK        = 1
	broadcastResultBadParams = 2
	broadcastResultFailed    = 3
	broadcastResultDisabled  = 4
)

// SimStatusInfo 手机端 SIM 卡实时诊断信息
type SimStatusInfo struct {
	Slot                int    `json:"slot"`
	SimIso              string `json:"simIso"`
	NetworkIso          string `json:"networkIso"`
	CarrierName         string `json:"carrierName"`
	NetworkOperatorName string `json:"networkOperatorName"`
	MccMnc              string `json:"mccMnc"`
	Mcc                 string `json:"mcc"`
	Mnc                 string `json:"mnc"`
	State               string `json:"state"`
}

// SimActionResult 下发 SIM 预设/还原的结果。
type SimActionResult struct {
	Success bool   `json:"success"`
	Country string `json:"country"`
	Action  string `json:"action"`
	Message string `json:"message"`
	Output  string `json:"output"`
}

// ProfileSyncResult 方案文件同步/备份/导入结果。
type ProfileSyncResult struct {
	Success bool   `json:"success"`
	Action  string `json:"action"`
	Count   int    `json:"count"`
	Source  string `json:"source"`
	Target  string `json:"target"`
	Message string `json:"message"`
}

// parseGetpropOutput 解析 `getprop` 的 "[key]: [value]" 输出。
func parseGetpropOutput(output string) map[string]string {
	props := make(map[string]string)
	for _, line := range strings.Split(output, "\n") {
		line = strings.TrimSpace(strings.TrimSuffix(line, "\r"))
		if !strings.HasPrefix(line, "[") {
			continue
		}
		idx := strings.Index(line, "]: [")
		if idx < 0 {
			continue
		}
		key := strings.TrimSpace(line[1:idx])
		rest := line[idx+4:]
		if strings.HasSuffix(rest, "]") {
			rest = rest[:len(rest)-1]
		}
		props[key] = strings.TrimSpace(rest)
	}
	return props
}

func splitPropList(value string) []string {
	trimmed := strings.TrimSpace(value)
	if trimmed == "" {
		return nil
	}
	parts := strings.Split(trimmed, ",")
	for i := range parts {
		parts[i] = strings.TrimSpace(parts[i])
	}
	return parts
}

func pickPart(list []string, idx int) string {
	if idx >= 0 && idx < len(list) {
		return list[idx]
	}
	return ""
}

func splitMccMnc(numeric string) (string, string) {
	n := strings.TrimSpace(numeric)
	if n == "" {
		return "", ""
	}
	if len(n) < 3 {
		return n, ""
	}
	return n[:3], n[3:]
}

// parseSimStatusFromProps 从 getprop 属性表解析各卡槽 SIM 诊断信息。
// 兼容单卡、双卡（逗号分隔的多值属性）以及属性缺失（返回空列表）。
func parseSimStatusFromProps(props map[string]string) []SimStatusInfo {
	states := splitPropList(props["gsm.sim.state"])
	simIso := splitPropList(props["gsm.sim.operator.iso-country"])
	netIso := splitPropList(props["gsm.operator.iso-country"])
	alpha := splitPropList(props["gsm.sim.operator.alpha"])
	netAlpha := splitPropList(props["gsm.operator.alpha"])
	numeric := splitPropList(props["gsm.sim.operator.numeric"])
	netNumeric := splitPropList(props["gsm.operator.numeric"])

	// 卡槽数量以 SIM 侧属性为准（getprop 中 gsm.operator.* 常按手机物理卡槽数返回，
	// 单卡机也可能出现 "jp,jp"，不能据此误判为双卡）。SIM 属性完全缺失时才退回网络侧属性。
	count := 0
	for _, list := range [][]string{states, simIso, alpha, numeric} {
		if len(list) > count {
			count = len(list)
		}
	}
	if count == 0 {
		for _, list := range [][]string{netIso, netAlpha, netNumeric} {
			if len(list) > count {
				count = len(list)
			}
		}
	}

	result := make([]SimStatusInfo, 0, count)
	for i := 0; i < count; i++ {
		st := pickPart(states, i)
		iso := strings.ToUpper(pickPart(simIso, i))
		carrier := pickPart(alpha, i)
		net := strings.ToUpper(pickPart(netIso, i))
		mccmnc := pickPart(numeric, i)
		if mccmnc == "" {
			mccmnc = pickPart(netNumeric, i)
		}

		if strings.EqualFold(st, "ABSENT") && iso == "" && carrier == "" && mccmnc == "" {
			continue
		}
		if st == "" && iso == "" && carrier == "" && net == "" && mccmnc == "" && pickPart(alpha, i) == "" && pickPart(netAlpha, i) == "" {
			continue
		}

		mcc, mnc := splitMccMnc(mccmnc)
		result = append(result, SimStatusInfo{
			Slot:                i + 1,
			SimIso:              iso,
			NetworkIso:          net,
			CarrierName:         carrier,
			NetworkOperatorName: pickPart(netAlpha, i),
			MccMnc:              mccmnc,
			Mcc:                 mcc,
			Mnc:                 mnc,
			State:               st,
		})
	}
	return result
}

var (
	reServiceState  = regexp.MustCompile(`mServiceState=(.*)$`)
	reIsoCountry    = regexp.MustCompile(`isoCountry=([A-Za-z]{0,3})`)
	reOperatorNum   = regexp.MustCompile(`operatorNumeric=([0-9]+)`)
	reOperatorAlpha = regexp.MustCompile(`operatorAlphaLong=(.+?)\s+(?:operatorAlphaShort|operatorNumeric|isoCountry)`)
	reSimCountryIso = regexp.MustCompile(`mSimCountryIso=([A-Za-z]{0,3})`)
	reSimState      = regexp.MustCompile(`mSimState=([A-Za-z_]+)`)
	rePhoneId       = regexp.MustCompile(`Phone\s*Id\s*=\s*(\d+)`)
	reSimNumeric    = regexp.MustCompile(`mSimOperatorNumeric=([0-9]+)`)
	reSimAlpha      = regexp.MustCompile(`mSimOperatorAlpha=(\S+)`)
)

// parseTelephonyRegistry 是 getprop 不可用（部分定制 ROM）时的兜底解析，
// 尽量从 `dumpsys telephony.registry` 中提取运营商/国家码/卡槽状态。
func parseTelephonyRegistry(output string) []SimStatusInfo {
	type slotData struct {
		simIso, netIso, simAlpha, netAlpha, numeric, state string
	}
	slots := make(map[int]*slotData)
	order := make([]int, 0)
	ensure := func(idx int) *slotData {
		if d, ok := slots[idx]; ok {
			return d
		}
		d := &slotData{}
		slots[idx] = d
		order = append(order, idx)
		return d
	}

	current := 0
	nextIdx := 0
	for _, rawLine := range strings.Split(output, "\n") {
		line := strings.TrimSpace(rawLine)
		if line == "" {
			continue
		}
		if m := rePhoneId.FindStringSubmatch(line); len(m) == 2 {
			if id, err := strconv.Atoi(m[1]); err == nil {
				current = id
				ensure(current)
			}
			continue
		}
		if m := reServiceState.FindStringSubmatch(line); len(m) == 2 {
			body := m[1]
			d := ensure(current)
			if mm := reIsoCountry.FindStringSubmatch(body); len(mm) == 2 {
				d.netIso = mm[1]
			}
			if mm := reOperatorNum.FindStringSubmatch(body); len(mm) == 2 {
				if d.numeric == "" {
					d.numeric = mm[1]
				}
			}
			if mm := reOperatorAlpha.FindStringSubmatch(body); len(mm) == 2 {
				d.netAlpha = strings.TrimSpace(mm[1])
			}
			nextIdx++
			if nextIdx > current {
				current = nextIdx
			}
			continue
		}
		d := ensure(current)
		if m := reSimCountryIso.FindStringSubmatch(line); len(m) == 2 {
			d.simIso = m[1]
		}
		if m := reSimState.FindStringSubmatch(line); len(m) == 2 {
			d.state = strings.ToUpper(m[1])
		}
		if m := reSimNumeric.FindStringSubmatch(line); len(m) == 2 {
			d.numeric = m[1]
		}
		if m := reSimAlpha.FindStringSubmatch(line); len(m) == 2 {
			d.simAlpha = m[1]
		}
	}

	result := make([]SimStatusInfo, 0, len(order))
	slotNo := 0
	for _, idx := range order {
		d := slots[idx]
		slotNo++
		if d.simIso == "" && d.netIso == "" && d.simAlpha == "" && d.netAlpha == "" && d.numeric == "" && d.state == "" {
			continue
		}
		mcc, mnc := splitMccMnc(d.numeric)
		carrier := d.simAlpha
		if carrier == "" {
			carrier = d.netAlpha
		}
		result = append(result, SimStatusInfo{
			Slot:                slotNo,
			SimIso:              strings.ToUpper(d.simIso),
			NetworkIso:          strings.ToUpper(d.netIso),
			CarrierName:         carrier,
			NetworkOperatorName: d.netAlpha,
			MccMnc:              d.numeric,
			Mcc:                 mcc,
			Mnc:                 mnc,
			State:               d.state,
		})
	}
	return result
}

// GetSimStatus 通过 ADB 读取手机当前 SIM 卡实时国家码与运营商状态。
// 优先一次 `getprop` 读取全部属性；若属性为空再回退 `dumpsys telephony.registry`。
func (a *App) GetSimStatus() ([]SimStatusInfo, error) {
	dev, err := a.currentDevice()
	if err != nil {
		return nil, err
	}

	out, err := a.deviceShell(dev, "getprop")
	if err != nil {
		return nil, fmt.Errorf("读取 SIM 状态失败: %v", err)
	}
	sims := parseSimStatusFromProps(parseGetpropOutput(out))
	if len(sims) == 0 {
		if dump, derr := a.deviceShell(dev, "dumpsys", "telephony.registry"); derr == nil {
			sims = parseTelephonyRegistry(dump)
		}
	}
	if sims == nil {
		sims = []SimStatusInfo{}
	}
	return sims, nil
}

// hasAutomationReceiver 检查手机端 Nrfr 是否注册了指定自动化广播接收器。
// 先尝试 `cmd package query-receivers`，命令不可用时回退 `dumpsys package`。
func (a *App) hasAutomationReceiver(dev *gadbDevice, action string) bool {
	if out, err := a.deviceShell(dev, "cmd", "package", "query-receivers", "--brief", "-a", action, "-p", nrfrPackage); err == nil {
		lower := strings.ToLower(out)
		if strings.Contains(lower, nrfrPackage) {
			return true
		}
		trimmed := strings.TrimSpace(lower)
		// 命令正常执行且明确没有 receiver
		if trimmed == "" || strings.Contains(trimmed, "no receivers") || strings.Contains(trimmed, "no activities") {
			return false
		}
		if !strings.Contains(trimmed, "error") && !strings.Contains(trimmed, "unknown") && !strings.Contains(trimmed, "usage") && !strings.Contains(trimmed, "can't find") {
			return false
		}
		// 其余情况（命令不支持等）回退 dumpsys
	}
	if dump, err := a.deviceShell(dev, "dumpsys", "package", nrfrPackage); err == nil {
		return strings.Contains(dump, action)
	}
	return false
}

// parseBroadcastResult 解析 `am broadcast` 输出中的 result code 与 extras 中的 message。
func parseBroadcastResult(output string) (int, string, bool) {
	const marker = "Broadcast completed: result="
	idx := strings.LastIndex(output, marker)
	if idx < 0 {
		return 0, "", false
	}
	rest := strings.TrimSpace(output[idx+len(marker):])
	end := strings.IndexAny(rest, " \t\r\n")
	codeStr := rest
	if end >= 0 {
		codeStr = rest[:end]
	}
	// am broadcast 常见格式为 "result=1, data=..."，去掉尾随逗号
	codeStr = strings.TrimRight(codeStr, ",")
	code, err := strconv.Atoi(codeStr)
	if err != nil {
		return 0, "", false
	}
	message := ""
	if m := regexp.MustCompile(`message=([^}\]]+)`).FindStringSubmatch(rest); len(m) == 2 {
		message = strings.TrimSpace(m[1])
	}
	return code, message, true
}

func automationDisabledMessage(action string) string {
	return "手机端未开启「外部自动化控制」：未在 " + nrfrPackage + " 中找到接收器 " + action + "。" +
		"请在手机上打开 Nrfr → 设置 → 打开「外部自动化控制（允许桌面端下发预设）」后重试。"
}

// ApplySimPreset 通过手机端 Nrfr 的自动化广播下发国家码预设或还原默认。
// countryCode: 两位 ISO 国家码（JP/US/GB/SG 等）；空字符串、"DEFAULT"、"RESTORE" 表示还原默认。
func (a *App) ApplySimPreset(countryCode string) (SimActionResult, error) {
	code := strings.ToUpper(strings.TrimSpace(countryCode))
	result := SimActionResult{Country: code}

	restore := code == "" || code == "DEFAULT" || code == "RESTORE" || code == "默认" || code == "还原"
	if restore {
		code = ""
		result.Country = ""
		result.Action = "restore"
	} else {
		result.Action = "apply"
		if !isValidCountryCode(code) {
			return result, fmt.Errorf("国家码格式不正确：%q 不是两位字母国家码（例如 JP、US、GB、SG）", countryCode)
		}
	}

	dev, err := a.currentDevice()
	if err != nil {
		return result, err
	}

	installed, err := a.isPackageInstalled(nrfrPackage)
	if err != nil {
		return result, fmt.Errorf("检查 Nrfr 安装状态失败: %v", err)
	}
	if !installed {
		return result, errors.New("手机端未安装 Nrfr 应用，请先安装后再下发预设")
	}

	if !a.hasAutomationReceiver(dev, nrfrActionApplyCountry) {
		msg := automationDisabledMessage(nrfrActionApplyCountry)
		result.Message = msg
		a.logf(logLevelWarn, "下发预设失败：%s", msg)
		return result, errors.New(msg)
	}

	var out string
	if restore {
		out, err = a.deviceShell(dev, "am", "broadcast", "-a", nrfrActionApplyCountry, "-p", nrfrPackage, "--ez", "restore", "true")
	} else {
		out, err = a.deviceShell(dev, "am", "broadcast", "-a", nrfrActionApplyCountry, "-p", nrfrPackage, "--es", "country", code)
	}
	result.Output = strings.TrimSpace(out)
	if err != nil {
		msg := fmt.Sprintf("下发预设失败（ADB 执行出错）: %v %s", err, summarizeOutput(out, nil))
		result.Message = msg
		a.logf(logLevelError, "%s", msg)
		return result, errors.New(msg)
	}

	codeRes, extraMsg, ok := parseBroadcastResult(out)
	if !ok {
		msg := "无法确认手机端是否执行成功：adb 输出中没有 Broadcast completed 结果，未做任何更改。请确认手机端 Nrfr 已开启外部自动化控制后重试。"
		result.Message = msg
		a.logf(logLevelWarn, "下发预设结果未知: %s", summarizeOutput(out, nil))
		return result, errors.New(msg)
	}

	switch codeRes {
	case broadcastResultOK:
		if restore {
			result.Message = "已下发还原默认请求，手机端已确认执行"
		} else {
			result.Message = fmt.Sprintf("已下发预设 %s，手机端已确认执行", code)
		}
		result.Success = true
		a.logf(logLevelInfo, "%s", result.Message)
		return result, nil
	case broadcastResultBadParams:
		result.Message = joinNonEmpty("：", "手机端拒绝了请求（参数无效）", extraMsg)
	case broadcastResultFailed:
		result.Message = joinNonEmpty("：", "手机端执行失败（请确认 Shizuku 服务已启动并已授权 Nrfr）", extraMsg)
	case broadcastResultDisabled:
		result.Message = joinNonEmpty("：", "手机端已关闭外部自动化控制，请在手机上重新打开后再试", extraMsg)
	default:
		result.Message = fmt.Sprintf("手机端未处理自动化请求（result=%d），未做任何更改。请在手机上确认已开启外部自动化控制并已启动 Shizuku。", codeRes)
		if extraMsg != "" {
			result.Message += " 手机端返回: " + extraMsg
		}
	}
	a.logf(logLevelWarn, "下发预设未成功: %s", result.Message)
	return result, errors.New(result.Message)
}

// isValidCountryCode 校验 ISO 3166-1 alpha-2 国家码。
func isValidCountryCode(code string) bool {
	if len(code) != 2 {
		return false
	}
	for i := 0; i < 2; i++ {
		c := code[i]
		if c < 'A' || c > 'Z' {
			return false
		}
	}
	return true
}

// localProfilesPath 桌面端缓存的方案文件路径（用户配置目录）。
func (a *App) localProfilesPath() (string, error) {
	dir, err := a.userConfigDir()
	if err != nil {
		return "", err
	}
	return filepath.Join(dir, "nrfr-profiles.json"), nil
}

// countProfilesJSON 校验并统计 nrfr-profiles.json 中的方案数量。
// 支持 {"version":1,"profiles":[...]}、纯数组 [...] 以及单个方案对象。
func countProfilesJSON(data []byte) (int, error) {
	trimmed := bytes.TrimSpace(data)
	if len(trimmed) == 0 {
		return 0, errors.New("方案文件为空")
	}
	if trimmed[0] == '[' {
		var arr []json.RawMessage
		if err := json.Unmarshal(trimmed, &arr); err != nil {
			return 0, fmt.Errorf("方案文件不是有效的 JSON 数组: %v", err)
		}
		return countProfileObjects(arr)
	}
	var root struct {
		Profiles []json.RawMessage `json:"profiles"`
	}
	if err := json.Unmarshal(trimmed, &root); err == nil && root.Profiles != nil {
		return countProfileObjects(root.Profiles)
	}
	var obj map[string]json.RawMessage
	if err := json.Unmarshal(trimmed, &obj); err != nil {
		return 0, fmt.Errorf("方案文件不是有效的 JSON: %v", err)
	}
	if len(obj) == 0 {
		return 0, errors.New("方案文件中没有有效方案")
	}
	return 1, nil
}

func countProfileObjects(items []json.RawMessage) (int, error) {
	count := 0
	for _, raw := range items {
		var obj map[string]interface{}
		if err := json.Unmarshal(raw, &obj); err == nil && len(obj) > 0 {
			count++
		}
	}
	if count == 0 {
		return 0, errors.New("方案文件中没有有效方案")
	}
	return count, nil
}

func (a *App) saveLocalProfiles(data []byte) (string, error) {
	target, err := a.localProfilesPath()
	if err != nil {
		return "", err
	}
	if err := os.MkdirAll(filepath.Dir(target), 0o700); err != nil {
		return "", fmt.Errorf("创建配置目录失败: %v", err)
	}
	if err := os.WriteFile(target, data, 0o600); err != nil {
		return "", fmt.Errorf("保存方案到电脑失败: %v", err)
	}
	return target, nil
}

var nrfrProfileRemotePaths = []string{
	"/sdcard/nrfr-profiles.json",
	"/sdcard/Download/nrfr-profiles.json",
	"/sdcard/Android/data/" + nrfrPackage + "/files/nrfr-profiles.json",
	"/data/local/tmp/nrfr-profiles.json",
}

// readProfilesFromDevice 尝试从设备上已知位置读取 nrfr-profiles.json。
func (a *App) readProfilesFromDevice(dev *gadbDevice) (path string, data []byte, count int, ok bool) {
	for _, p := range nrfrProfileRemotePaths {
		out, err := a.deviceShell(dev, "cat", p)
		if err != nil {
			continue
		}
		trimmed := strings.TrimSpace(out)
		lower := strings.ToLower(trimmed)
		if trimmed == "" || strings.Contains(lower, "no such file") || strings.Contains(lower, "permission denied") || strings.Contains(lower, "is a directory") {
			continue
		}
		if trimmed[0] != '{' && trimmed[0] != '[' {
			continue
		}
		n, cerr := countProfilesJSON([]byte(trimmed))
		if cerr != nil {
			continue
		}
		return p, []byte(trimmed), n, true
	}
	return "", nil, 0, false
}

// SyncProfilesFromPhone 从手机读取 nrfr-profiles.json 并缓存到用户配置目录。
func (a *App) SyncProfilesFromPhone() (ProfileSyncResult, error) {
	result := ProfileSyncResult{Action: "sync_from_phone"}
	dev, err := a.currentDevice()
	if err != nil {
		return result, err
	}

	src, data, count, ok := a.readProfilesFromDevice(dev)
	if !ok && a.hasAutomationReceiver(dev, nrfrActionExportProfiles) {
		// 请求手机端导出方案到 /sdcard/nrfr-profiles.json 后再读取
		exportPath := "/sdcard/nrfr-profiles.json"
		out, berr := a.deviceShell(dev, "am", "broadcast", "-a", nrfrActionExportProfiles, "-p", nrfrPackage, "--es", "path", exportPath)
		if berr == nil {
			if code, msg, parsed := parseBroadcastResult(out); parsed && code == broadcastResultOK {
				time.Sleep(300 * time.Millisecond)
				src, data, count, ok = a.readProfilesFromDevice(dev)
			} else if msg != "" {
				result.Message = "手机端导出方案失败: " + msg
			}
		}
	}
	if !ok {
		result.Message = "未在手机上找到 nrfr-profiles.json（已检查 /sdcard、Download、Android/data 与 /data/local/tmp）。请先在手机端导出方案，或确认手机端已开启外部自动化控制。"
		return result, errors.New(result.Message)
	}

	target, err := a.saveLocalProfiles(data)
	if err != nil {
		result.Source = src
		result.Message = err.Error()
		return result, err
	}
	result.Success = true
	result.Count = count
	result.Source = src
	result.Target = target
	result.Message = fmt.Sprintf("已从手机同步 %d 个方案（%s）到电脑: %s", count, src, target)
	a.logf(logLevelInfo, "%s", result.Message)
	return result, nil
}

// ExportProfilesBackup 将电脑缓存的方案另存为 nrfr-profiles.json（系统保存对话框）。
func (a *App) ExportProfilesBackup() (ProfileSyncResult, error) {
	result := ProfileSyncResult{Action: "backup_to_file"}
	if a.ctx == nil {
		return result, errors.New("当前不在桌面运行环境中，无法打开保存对话框")
	}
	local, err := a.localProfilesPath()
	if err != nil {
		return result, err
	}
	data, err := os.ReadFile(local)
	if err != nil {
		if os.IsNotExist(err) {
			result.Message = "电脑上还没有方案缓存，请先点击「从手机同步方案」"
			return result, errors.New(result.Message)
		}
		result.Message = fmt.Sprintf("读取本地方案失败: %v", err)
		return result, errors.New(result.Message)
	}
	count, err := countProfilesJSON(data)
	if err != nil {
		result.Message = err.Error()
		return result, err
	}

	target, err := wailsSaveFileDialog(a.ctx, "备份方案文件", "nrfr-profiles.json", "JSON 方案文件 (*.json)", "*.json")
	if err != nil {
		result.Message = "打开保存对话框失败: " + err.Error()
		return result, errors.New(result.Message)
	}
	if strings.TrimSpace(target) == "" {
		result.Message = "已取消备份"
		return result, nil
	}
	if err := os.WriteFile(target, data, 0o600); err != nil {
		result.Message = fmt.Sprintf("写入方案文件失败: %v", err)
		return result, errors.New(result.Message)
	}
	result.Success = true
	result.Count = count
	result.Source = local
	result.Target = target
	result.Message = fmt.Sprintf("已备份 %d 个方案到: %s", count, target)
	a.logf(logLevelInfo, "%s", result.Message)
	return result, nil
}

// ImportProfilesBackup 从本地 nrfr-profiles.json 导入方案到电脑缓存（系统打开对话框）。
func (a *App) ImportProfilesBackup() (ProfileSyncResult, error) {
	result := ProfileSyncResult{Action: "import_from_file"}
	if a.ctx == nil {
		return result, errors.New("当前不在桌面运行环境中，无法打开文件对话框")
	}
	src, err := wailsOpenFileDialog(a.ctx, "选择 nrfr-profiles.json 方案文件", "JSON 方案文件 (*.json)", "*.json")
	if err != nil {
		result.Message = "打开文件对话框失败: " + err.Error()
		return result, errors.New(result.Message)
	}
	if strings.TrimSpace(src) == "" {
		result.Message = "已取消导入"
		return result, nil
	}
	data, err := os.ReadFile(src)
	if err != nil {
		result.Message = fmt.Sprintf("读取方案文件失败: %v", err)
		return result, errors.New(result.Message)
	}
	count, err := countProfilesJSON(data)
	if err != nil {
		result.Message = "方案文件无效: " + err.Error()
		return result, errors.New(result.Message)
	}
	target, err := a.saveLocalProfiles(data)
	if err != nil {
		result.Message = err.Error()
		return result, err
	}
	result.Success = true
	result.Count = count
	result.Source = src
	result.Target = target
	result.Message = fmt.Sprintf("已从文件导入 %d 个方案到电脑缓存，可点击「推送到手机」应用: %s", count, target)
	a.logf(logLevelInfo, "%s", result.Message)
	return result, nil
}

// PushProfilesToPhone 把电脑缓存的方案推送到手机并请求手机端导入。
// 只有手机端返回 result=1 才表示导入成功；未开启外部自动化控制时会明确告知“未确认导入”。
func (a *App) PushProfilesToPhone() (ProfileSyncResult, error) {
	result := ProfileSyncResult{Action: "push_to_phone"}
	dev, err := a.currentDevice()
	if err != nil {
		return result, err
	}
	local, err := a.localProfilesPath()
	if err != nil {
		return result, err
	}
	data, err := os.ReadFile(local)
	if err != nil {
		if os.IsNotExist(err) {
			result.Message = "电脑上还没有方案缓存，请先「从手机同步」或「从备份导入」"
			return result, errors.New(result.Message)
		}
		result.Message = fmt.Sprintf("读取本地方案失败: %v", err)
		return result, errors.New(result.Message)
	}
	count, err := countProfilesJSON(data)
	if err != nil {
		result.Message = "本地方案文件无效: " + err.Error()
		return result, err
	}

	installed, err := a.isPackageInstalled(nrfrPackage)
	if err != nil {
		return result, fmt.Errorf("检查 Nrfr 安装状态失败: %v", err)
	}
	if !installed {
		result.Message = "手机端未安装 Nrfr 应用，请先安装"
		return result, errors.New(result.Message)
	}

	file, err := os.Open(local)
	if err != nil {
		return result, fmt.Errorf("打开本地方案文件失败: %v", err)
	}
	defer file.Close()

	remotePath := "/data/local/tmp/nrfr-profiles.json"
	if err := dev.Push(file, remotePath, time.Now()); err != nil {
		result.Message = fmt.Sprintf("推送方案文件失败: %v", err)
		return result, errors.New(result.Message)
	}
	result.Count = count
	result.Source = local
	result.Target = remotePath

	if !a.hasAutomationReceiver(dev, nrfrActionImportProfiles) {
		// 尽量再放一份到 /sdcard，方便用户在手机端手动导入；但不宣称已导入
		if f2, err2 := os.Open(local); err2 == nil {
			_ = dev.Push(f2, "/sdcard/nrfr-profiles.json", time.Now())
			_ = f2.Close()
		}
		result.Message = "方案文件已推送到手机 " + remotePath + "（另存一份 /sdcard/nrfr-profiles.json），但手机端未开启「外部自动化控制」，无法确认导入。" +
			"请在手机端打开 Nrfr → 设置 → 外部自动化控制后重试，或在手机端手动导入 /sdcard/nrfr-profiles.json。"
		a.logf(logLevelWarn, "%s", result.Message)
		return result, nil
	}

	out, berr := a.deviceShell(dev, "am", "broadcast", "-a", nrfrActionImportProfiles, "-p", nrfrPackage, "--es", "path", remotePath)
	if berr != nil {
		result.Message = fmt.Sprintf("请求手机端导入方案失败: %v %s", berr, summarizeOutput(out, nil))
		return result, errors.New(result.Message)
	}
	code, extraMsg, parsed := parseBroadcastResult(out)
	if !parsed || code != broadcastResultOK {
		result.Message = fmt.Sprintf("方案文件已推送到手机 %s，但手机端未确认导入（result=%d）。请确认手机端已开启外部自动化控制并启动 Shizuku 后重试。", remotePath, code)
		if extraMsg != "" {
			result.Message += " 手机端返回: " + extraMsg
		}
		a.logf(logLevelWarn, "%s", result.Message)
		return result, nil
	}
	result.Success = true
	result.Message = fmt.Sprintf("已推送并确认导入 %d 个方案到手机", count)
	a.logf(logLevelInfo, "%s", result.Message)
	return result, nil
}
