package main

import (
	"encoding/json"
	"os"
	"path/filepath"
	"reflect"
	"strings"
	"testing"
	"time"
)

func TestPackageInstalledInOutputExactMatch(t *testing.T) {
	tests := []struct {
		name    string
		output  string
		pkg     string
		want    bool
		wantErr bool
	}{
		{
			name:   "exact line match",
			output: "package:com.github.nrfr\npackage:com.android.chrome\n",
			pkg:    "com.github.nrfr",
			want:   true,
		},
		{
			name:   "CRLF and whitespace around line",
			output: "  package:com.github.nrfr  \r\n",
			pkg:    "com.github.nrfr",
			want:   true,
		},
		{
			name:   "same-prefix package must not match",
			output: "package:com.github.nrfr.beta\npackage:com.github.nrfr.client\n",
			pkg:    "com.github.nrfr",
			want:   false,
		},
		{
			name:   "shorter package must not match longer target",
			output: "package:com.github\n",
			pkg:    "com.github.nrfr",
			want:   false,
		},
		{
			name:   "prefix embedded in different line not matched",
			output: "package:com.github.nrfrx\n",
			pkg:    "com.github.nrfr",
			want:   false,
		},
		{
			name:   "not installed",
			output: "package:com.android.settings\npackage:com.android.systemui\n",
			pkg:    "com.github.nrfr",
			want:   false,
		},
		{
			name:   "empty output is not installed",
			output: "",
			pkg:    "com.github.nrfr",
			want:   false,
		},
		{
			name:    "pm service error is propagated",
			output:  "cmd: Can't find service: package\n",
			pkg:     "com.github.nrfr",
			want:    false,
			wantErr: true,
		},
		{
			name:    "daemon error is propagated",
			output:  "error: device 'abc' not found\n",
			pkg:     "com.github.nrfr",
			want:    false,
			wantErr: true,
		},
	}

	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := packageInstalledInOutput(tc.output, tc.pkg)
			if tc.wantErr {
				if err == nil {
					t.Fatalf("expected error, got nil (matched=%v)", got)
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error: %v", err)
			}
			if got != tc.want {
				t.Fatalf("packageInstalledInOutput(%q, %q) = %v, want %v", tc.output, tc.pkg, got, tc.want)
			}
		})
	}
}

func TestCompareVersions(t *testing.T) {
	tests := []struct {
		v1, v2 string
		want   int
	}{
		// 版本高低
		{"1.3.0", "1.2.0", 1},
		{"1.2.0", "1.3.0", -1},
		{"1.2.0", "1.2.0", 0},
		// 预发布后缀
		{"1.3.0-r12", "1.3.0", -1},
		{"1.3.0", "1.3.0-r12", 1},
		{"1.2.9", "1.3.0-r12", -1},
		{"1.3.0-r12", "1.3.0-r11", 1},
		{"1.3.0-r12", "1.3.0-r2", 1},
		{"1.3.0-r12", "1.3.0-r12", 0},
		{"1.3.0-alpha.1", "1.3.0-alpha.2", -1},
		{"1.3.0-rc.1", "1.3.0-beta.9", 1},
		// 不等长版本号
		{"1.3", "1.3.0", 0},
		{"1.3.0.1", "1.3.0", 1},
		{"1.3.0", "1.3.0.2", -1},
		{"2", "1.9.9", 1},
		// 非法分段按 0 处理，不 panic
		{"1.x.0", "1.0.0", 0},
		{"1.3.abc", "1.3.0", 0},
		{"1.3.0", "1.2.x", 1},
		// 忽略 v 前缀与构建元数据
		{"v1.3.0", "1.3.0", 0},
		{"1.3.0+build7", "1.3.0", 0},
		{"V1.2.0", "v1.3.0", -1},
		// 空字符串
		{"", "0.0.0", 0},
		{"", "1.0.0", -1},
	}

	for _, tc := range tests {
		t.Run(tc.v1+"_vs_"+tc.v2, func(t *testing.T) {
			got := compareVersions(tc.v1, tc.v2)
			if got != tc.want {
				t.Fatalf("compareVersions(%q, %q) = %d, want %d", tc.v1, tc.v2, got, tc.want)
			}
			// 对称性
			rev := compareVersions(tc.v2, tc.v1)
			if rev != -got {
				t.Fatalf("compareVersions(%q, %q) = %d, expected %d (symmetry broken)", tc.v2, tc.v1, rev, -got)
			}
		})
	}
}

func TestResolvedAppVersionFallback(t *testing.T) {
	orig := appVersion
	defer func() { appVersion = orig }()

	for _, raw := range []string{"", "0.0.0", "dev", "  "} {
		appVersion = raw
		if got := resolvedAppVersion(); got != defaultAppVersion {
			t.Fatalf("resolvedAppVersion() with appVersion=%q = %q, want %q", raw, got, defaultAppVersion)
		}
	}
	appVersion = "1.4.2-r3"
	if got := resolvedAppVersion(); got != "1.4.2-r3" {
		t.Fatalf("resolvedAppVersion() = %q, want 1.4.2-r3", got)
	}
}

func TestParseAdbDevicesOutput(t *testing.T) {
	output := "* daemon not running; starting now at tcp:5037\n" +
		"* daemon started successfully\n" +
		"List of devices attached\n" +
		"emulator-5554          device product:sdk_gphone64_x86_64 model:sdk_gphone64_x86_64 device:emu64xa transport_id:1\n" +
		"R58M12ABCDE            unauthorized usb:1-1 transport_id:2\n" +
		"192.168.1.5:5555       offline\n" +
		"ABC123XYZ              device product:SM_S918B model:SM_S918B device:b0q transport_id:3\n" +
		"\n" +
		"   \n" +
		"adb server version (36) doesn't match this client (41); killing...\n" +
		"error: something bad happened\n" +
		"\n"

	got := parseAdbDevicesOutput(output)
	if len(got) != 4 {
		t.Fatalf("got %d devices, want 4: %+v", len(got), got)
	}

	bySerial := make(map[string]DeviceInfo, len(got))
	for _, d := range got {
		bySerial[d.Serial] = d
	}

	tests := []struct {
		serial  string
		state   string
		product string
		model   string
	}{
		{"emulator-5554", "device", "sdk_gphone64_x86_64", "sdk_gphone64_x86_64"},
		{"R58M12ABCDE", "unauthorized", "", ""},
		{"192.168.1.5:5555", "offline", "", ""},
		{"ABC123XYZ", "device", "SM_S918B", "SM_S918B"},
	}
	for _, tc := range tests {
		d, ok := bySerial[tc.serial]
		if !ok {
			t.Fatalf("missing device %s in %+v", tc.serial, got)
		}
		if d.State != tc.state {
			t.Errorf("%s state = %q, want %q", tc.serial, d.State, tc.state)
		}
		if d.Product != tc.product {
			t.Errorf("%s product = %q, want %q", tc.serial, d.Product, tc.product)
		}
		if d.Model != tc.model {
			t.Errorf("%s model = %q, want %q", tc.serial, d.Model, tc.model)
		}
	}
}

func TestParseAdbDevicesOutputNoPermissions(t *testing.T) {
	output := "List of devices attached\n" +
		"0123456789ABCDEF       no permissions (user in plugdev group; are your udev rules wrong?); see [http://developer.android.com/tools/device.html]\n"
	got := parseAdbDevicesOutput(output)
	if len(got) != 1 {
		t.Fatalf("got %d devices, want 1: %+v", len(got), got)
	}
	if got[0].State != "no permissions" {
		t.Fatalf("state = %q, want %q", got[0].State, "no permissions")
	}
}

func TestParseAdbDevicesOutputEmpty(t *testing.T) {
	got := parseAdbDevicesOutput("List of devices attached\n\n")
	if len(got) != 0 {
		t.Fatalf("expected 0 devices, got %+v", got)
	}
}

func TestParseGetpropAndSimSingle(t *testing.T) {
	getprop := "[gsm.sim.state]: [READY]\n" +
		"[gsm.sim.operator.iso-country]: [jp]\n" +
		"[gsm.operator.iso-country]: [jp,jp]\n" +
		"[gsm.sim.operator.alpha]: [SoftBank]\n" +
		"[gsm.operator.alpha]: [SoftBank,SoftBank]\n" +
		"[gsm.sim.operator.numeric]: [44020]\n" +
		"[gsm.operator.numeric]: [44020,44020]\n" +
		"[ro.build.version.release]: [14]\n"
	props := parseGetpropOutput(getprop)
	if props["gsm.sim.operator.numeric"] != "44020" {
		t.Fatalf("parseGetpropOutput numeric = %q", props["gsm.sim.operator.numeric"])
	}

	sims := parseSimStatusFromProps(props)
	if len(sims) != 1 {
		t.Fatalf("got %d sims, want 1: %+v", len(sims), sims)
	}
	s := sims[0]
	if s.Slot != 1 || s.SimIso != "JP" || s.NetworkIso != "JP" || s.CarrierName != "SoftBank" {
		t.Errorf("unexpected sim fields: %+v", s)
	}
	if s.Mcc != "440" || s.Mnc != "20" || s.MccMnc != "44020" {
		t.Errorf("unexpected mcc/mnc: %+v", s)
	}
	if s.State != "READY" {
		t.Errorf("state = %q, want READY", s.State)
	}
}

func TestParseSimStatusFromPropsDual(t *testing.T) {
	props := map[string]string{
		"gsm.sim.state":               "READY,READY",
		"gsm.sim.operator.iso-country": "jp,us",
		"gsm.operator.iso-country":     "jp,us",
		"gsm.sim.operator.alpha":       "SoftBank,T-Mobile",
		"gsm.operator.alpha":           "SoftBank,T-Mobile",
		"gsm.sim.operator.numeric":     "44020,310260",
		"gsm.operator.numeric":         "44020,310260",
	}
	sims := parseSimStatusFromProps(props)
	if len(sims) != 2 {
		t.Fatalf("got %d sims, want 2: %+v", len(sims), sims)
	}
	if sims[0].Slot != 1 || sims[0].SimIso != "JP" || sims[0].MccMnc != "44020" || sims[0].CarrierName != "SoftBank" {
		t.Errorf("slot1 unexpected: %+v", sims[0])
	}
	if sims[1].Slot != 2 || sims[1].SimIso != "US" || sims[1].Mcc != "310" || sims[1].Mnc != "260" || sims[1].CarrierName != "T-Mobile" {
		t.Errorf("slot2 unexpected: %+v", sims[1])
	}
}

func TestParseSimStatusFromPropsMissingAndAbsent(t *testing.T) {
	// 完全缺失属性
	if sims := parseSimStatusFromProps(map[string]string{}); len(sims) != 0 {
		t.Fatalf("expected 0 sims for empty props, got %+v", sims)
	}
	if sims := parseSimStatusFromProps(nil); len(sims) != 0 {
		t.Fatalf("expected 0 sims for nil props, got %+v", sims)
	}

	// ABSENT 空卡槽被跳过
	absent := map[string]string{
		"gsm.sim.state": "ABSENT,READY",
		"gsm.sim.operator.iso-country": ",us",
		"gsm.operator.iso-country":     ",us",
		"gsm.sim.operator.alpha":       ",AT&T",
		"gsm.sim.operator.numeric":     ",310410",
	}
	sims := parseSimStatusFromProps(absent)
	if len(sims) != 1 {
		t.Fatalf("expected 1 present sim, got %d: %+v", len(sims), sims)
	}
	if sims[0].Slot != 2 || sims[0].SimIso != "US" || sims[0].CarrierName != "AT&T" || sims[0].MccMnc != "310410" {
		t.Errorf("unexpected slot data: %+v", sims[0])
	}

	// 只有部分属性：sim numeric 缺失时回退到 network numeric
	partial := map[string]string{
		"gsm.sim.state":           "READY",
		"gsm.sim.operator.iso-country": "gb",
		"gsm.operator.numeric":    "23415",
	}
	sims = parseSimStatusFromProps(partial)
	if len(sims) != 1 {
		t.Fatalf("expected 1 sim for partial props, got %+v", sims)
	}
	if sims[0].SimIso != "GB" || sims[0].Mcc != "234" || sims[0].Mnc != "15" || sims[0].MccMnc != "23415" {
		t.Errorf("unexpected partial sim: %+v", sims[0])
	}

	// 属性值带空白也应正确拆分
	spaced := map[string]string{
		"gsm.sim.state":               " READY , READY ",
		"gsm.sim.operator.iso-country": " jp , us ",
		"gsm.sim.operator.numeric":     " 44020 , 310260 ",
	}
	sims = parseSimStatusFromProps(spaced)
	if len(sims) != 2 || sims[0].SimIso != "JP" || sims[1].SimIso != "US" {
		t.Fatalf("unexpected spaced props parse: %+v", sims)
	}
}

func TestValidateWirelessAddress(t *testing.T) {
	valid := []string{
		"192.168.1.5:5555",
		"192.168.1.5:37000",
		"10.0.0.2:1",
		"localhost:5555",
		"my-phone.local:5555",
		" 192.168.1.5:5555 ",
		"[fe80::1]:5555",
	}
	for _, addr := range valid {
		if err := validateWirelessAddress(normalizeWirelessAddress(addr)); err != nil {
			t.Errorf("validateWirelessAddress(%q) unexpected error: %v", addr, err)
		}
	}

	invalid := []string{
		"",
		"192.168.1.5",
		"192.168.1.5:",
		":5555",
		"192.168.1.5:abc",
		"192.168.1.5:0",
		"192.168.1.5:65536",
		"192.168.1.5:5555:6666",
		"adb://192.168.1.5:5555",
		"http://192.168.1.5:5555",
		"192.168.1.5:5555 extra",
		"host name:5555",
		"999.1.1.1:5555",
	}
	for _, addr := range invalid {
		if err := validateWirelessAddress(addr); err == nil {
			t.Errorf("validateWirelessAddress(%q) expected error, got nil", addr)
		}
	}

	if err := validatePairingCode("123456"); err != nil {
		t.Errorf("validatePairingCode(123456) unexpected error: %v", err)
	}
	for _, bad := range []string{"", "12345", "1234567", "abcdef", "12 345"} {
		if err := validatePairingCode(bad); err == nil {
			t.Errorf("validatePairingCode(%q) expected error", bad)
		}
	}

	// 明确的中文错误提示
	err := validateWirelessAddress("192.168.1.5:abc")
	if err == nil || !strings.Contains(err.Error(), "端口") {
		t.Errorf("expected Chinese port error, got %v", err)
	}
}

func TestWirelessHistoryStore(t *testing.T) {
	tmp := t.TempDir()
	app := NewApp()
	app.cfgDir = tmp

	// 初始为空
	list, err := app.GetWirelessHistory()
	if err != nil {
		t.Fatalf("GetWirelessHistory initial error: %v", err)
	}
	if len(list) != 0 {
		t.Fatalf("expected empty history, got %+v", list)
	}

	// 记住多个地址，最新置顶、去重
	for _, addr := range []string{"192.168.1.5:5555", "192.168.1.6:5555", "192.168.1.5:5555"} {
		if err := app.rememberWirelessEndpoint(addr); err != nil {
			t.Fatalf("rememberWirelessEndpoint(%q) error: %v", addr, err)
		}
	}
	list, err = app.GetWirelessHistory()
	if err != nil {
		t.Fatalf("GetWirelessHistory error: %v", err)
	}
	if len(list) != 2 {
		t.Fatalf("expected 2 unique history entries, got %d: %+v", len(list), list)
	}
	if list[0].Address != "192.168.1.5:5555" || list[1].Address != "192.168.1.6:5555" {
		t.Fatalf("unexpected order: %+v", list)
	}
	if list[0].LastConnected == "" {
		t.Errorf("expected LastConnected timestamp to be set")
	}

	// 持久化在用户配置目录，而不是仓库路径
	histPath := filepath.Join(tmp, "wireless.json")
	if _, err := os.Stat(histPath); err != nil {
		t.Fatalf("wireless history file not written to config dir: %v", err)
	}
	data, err := os.ReadFile(histPath)
	if err != nil {
		t.Fatalf("read history file error: %v", err)
	}
	var raw struct {
		Version int                `json:"version"`
		Recent  []WirelessEndpoint `json:"recent"`
	}
	if err := json.Unmarshal(data, &raw); err != nil {
		t.Fatalf("history file invalid json: %v", err)
	}
	if raw.Version != 1 || len(raw.Recent) != 2 {
		t.Fatalf("unexpected history file content: %+v", raw)
	}

	// 重启后仍可读取（持久化）
	app2 := NewApp()
	app2.cfgDir = tmp
	list2, err := app2.GetWirelessHistory()
	if err != nil || len(list2) != 2 || list2[0].Address != "192.168.1.5:5555" {
		t.Fatalf("history not persisted across instances: %+v, err=%v", list2, err)
	}

	// 删除某个地址
	if err := app2.ForgetWirelessEndpoint("192.168.1.5:5555"); err != nil {
		t.Fatalf("forget error: %v", err)
	}
	list3, _ := app2.GetWirelessHistory()
	if len(list3) != 1 || list3[0].Address != "192.168.1.6:5555" {
		t.Fatalf("unexpected history after forget: %+v", list3)
	}

	// 损坏的 JSON 不应导致崩溃，返回空历史
	if err := os.WriteFile(histPath, []byte("{broken json"), 0o600); err != nil {
		t.Fatalf("write broken history: %v", err)
	}
	list4, _ := app2.GetWirelessHistory()
	if len(list4) != 0 {
		t.Fatalf("expected empty history for broken json, got %+v", list4)
	}

	// 非法地址不能写入历史
	if err := app.rememberWirelessEndpoint("not-a-valid-address"); err == nil {
		t.Errorf("rememberWirelessEndpoint accepted invalid address")
	}
}

func TestRedactSensitive(t *testing.T) {
	input := strings.Join([]string{
		"adb pair 192.168.1.5:37000 123456",
		"password=hunter2 token: abcdef",
		"--es code 654321",
		"Bearer eyJhbGciOi.payload.sig",
		"配对码：888888 密码: mysecret",
		"user alice@example.com home /home/alice/x win C:\\Users\\bob\\file",
		"hex 0123456789abcdef0123456789abcdef0123",
		"base64 QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9w",
	}, "\n")
	got := redactSensitive(input)

	secrets := []string{
		"123456", "hunter2", "abcdef", "654321",
		"eyJhbGciOi", "888888", "mysecret",
		"alice@example.com", "/home/alice", "\\bob\\",
		"0123456789abcdef0123456789abcdef0123",
		"QUJDREVGR0hJSktMTU5PUFFSU1RVVldYWVphYmNkZWZnaGlqa2xtbm9w",
	}
	for _, s := range secrets {
		if strings.Contains(got, s) {
			t.Errorf("redactSensitive leaked %q in:\n%s", s, got)
		}
	}
	// 保留上下文以便排障
	for _, keep := range []string{"192.168.1.5:37000", "C:\\Users\\***", "***@***", "adb pair"} {
		if !strings.Contains(got, keep) {
			t.Errorf("redactSensitive removed useful context %q in:\n%s", keep, got)
		}
	}
	// 幂等性
	if again := redactSensitive(got); again != got {
		t.Errorf("redactSensitive not idempotent:\nfirst:  %s\nsecond: %s", got, again)
	}
}

func TestRingBufferWrapAndCapacity(t *testing.T) {
	b := newRingBuffer(3)
	for _, msg := range []string{"first", "second", "third"} {
		b.add(logLevelInfo, msg)
	}
	snap := b.snapshot()
	if len(snap) != 3 {
		t.Fatalf("len snapshot = %d, want 3", len(snap))
	}
	if got := []string{snap[0].Message, snap[1].Message, snap[2].Message}; !reflect.DeepEqual(got, []string{"first", "second", "third"}) {
		t.Fatalf("unexpected order before wrap: %v", got)
	}

	// 超出容量后丢弃最旧条目，保持时间顺序
	for _, msg := range []string{"fourth", "fifth"} {
		b.add(logLevelWarn, msg)
	}
	snap = b.snapshot()
	if len(snap) != 3 {
		t.Fatalf("len snapshot after wrap = %d, want 3", len(snap))
	}
	if got := []string{snap[0].Message, snap[1].Message, snap[2].Message}; !reflect.DeepEqual(got, []string{"third", "fourth", "fifth"}) {
		t.Fatalf("unexpected order after wrap: %v", got)
	}
	for _, e := range snap[1:] {
		if e.Level != logLevelWarn {
			t.Errorf("level = %q, want %q", e.Level, logLevelWarn)
		}
		if e.Time == "" {
			t.Errorf("expected timestamp to be populated")
		}
	}

	// format 输出包含级别与消息
	formatted := b.format()
	if !strings.Contains(formatted, "[WARN] fifth") || !strings.Contains(formatted, "[INFO] third") {
		t.Errorf("unexpected formatted log:\n%s", formatted)
	}

	// 日志自动脱敏
	b2 := newRingBuffer(10)
	b2.add(logLevelError, "adb pair 10.0.0.2:5555 123456 failed password=topsecret")
	entries := b2.snapshot()
	if len(entries) != 1 {
		t.Fatalf("expected 1 entry, got %d", len(entries))
	}
	msg := entries[0].Message
	if strings.Contains(msg, "123456") || strings.Contains(msg, "topsecret") {
		t.Errorf("ring buffer entry not redacted: %s", msg)
	}
	if !strings.Contains(msg, "10.0.0.2:5555") {
		t.Errorf("ring buffer redaction removed address: %s", msg)
	}

	// 非正容量回退默认值
	if d := newRingBuffer(0); d.capacity != defaultLogCapacity {
		t.Errorf("default capacity = %d, want %d", d.capacity, defaultLogCapacity)
	}
}

func TestADBEndpointHelpers(t *testing.T) {
	host, port, ok := parseADBServerSocket("tcp:192.168.1.9:5038")
	if !ok || host != "192.168.1.9" || port != 5038 {
		t.Fatalf("parse tcp:192.168.1.9:5038 = (%q, %d, %v)", host, port, ok)
	}
	host, port, ok = parseADBServerSocket("tcp:[::1]:5039")
	if !ok || host != "::1" || port != 5039 {
		t.Fatalf("parse tcp:[::1]:5039 = (%q, %d, %v)", host, port, ok)
	}
	if _, _, ok := parseADBServerSocket("localabstract:adb"); ok {
		t.Errorf("expected localabstract socket to be rejected")
	}

	for _, text := range []string{
		"error: cannot connect to daemon at tcp:5037: Connection refused",
		"adb server version (36) doesn't match this client (41); killing...",
		"adb: failed to check server version: protocol fault (couldn't read status)",
	} {
		if !isADBConnectionError(text) {
			t.Errorf("isADBConnectionError(%q) = false, want true", text)
		}
	}
	for _, text := range []string{
		"package:com.github.nrfr",
		"Failure [INSTALL_FAILED_VERSION_DOWNGRADE]",
		"Success",
		"error: device offline",
	} {
		if isADBConnectionError(text) {
			t.Errorf("isADBConnectionError(%q) = true, want false", text)
		}
	}
}

func TestCountProfilesJSON(t *testing.T) {
	tests := []struct {
		name    string
		data    string
		want    int
		wantErr bool
	}{
		{"export format", `{"version":1,"profiles":[{"name":"JP"},{"name":"US"}]}`, 2, false},
		{"array format", `[{"name":"JP"}]`, 1, false},
		{"single object", `{"name":"JP"}`, 1, false},
		{"empty array", `[]`, 0, true},
		{"empty profiles", `{"version":1,"profiles":[]}`, 0, true},
		{"invalid json", `not json`, 0, true},
		{"empty input", ``, 0, true},
	}
	for _, tc := range tests {
		t.Run(tc.name, func(t *testing.T) {
			got, err := countProfilesJSON([]byte(tc.data))
			if tc.wantErr {
				if err == nil {
					t.Fatalf("expected error, got count=%d", got)
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error: %v", err)
			}
			if got != tc.want {
				t.Fatalf("countProfilesJSON(%s) = %d, want %d", tc.data, got, tc.want)
			}
		})
	}
}

func TestLogDeviceChangesOnlyLogsTransitions(t *testing.T) {
	app := NewApp()
	done := make(chan struct{})
	go func() {
		app.logDeviceChanges([]DeviceInfo{{Serial: "A", State: "unauthorized"}})
		app.logDeviceChanges([]DeviceInfo{{Serial: "A", State: "unauthorized"}})
		app.logDeviceChanges([]DeviceInfo{{Serial: "A", State: "device"}})
		app.logDeviceChanges(nil)
		close(done)
	}()
	select {
	case <-done:
	case <-time.After(2 * time.Second):
		t.Fatal("logDeviceChanges deadlocked")
	}
	entries := app.GetDiagnosticLog()
	if len(entries) != 3 {
		t.Fatalf("expected 3 transition entries, got %d: %+v", len(entries), entries)
	}
	if !strings.Contains(entries[0].Message, "unauthorized") ||
		!strings.Contains(entries[1].Message, "unauthorized -> device") ||
		!strings.Contains(entries[2].Message, "已断开") {
		t.Fatalf("unexpected log entries: %+v", entries)
	}
}

func TestParseBroadcastResult(t *testing.T) {
	code, msg, ok := parseBroadcastResult("Broadcast completed: result=1, data=\"ok\"")
	if !ok || code != 1 {
		t.Fatalf("parse result=1 failed: code=%d ok=%v", code, ok)
	}
	code, msg, ok = parseBroadcastResult("Broadcast completed: result=3, data=\"x\" message=Shizuku not running")
	if !ok || code != 3 || !strings.Contains(msg, "Shizuku") {
		t.Fatalf("parse result=3 failed: code=%d msg=%q ok=%v", code, msg, ok)
	}
	if _, _, ok := parseBroadcastResult("nothing here"); ok {
		t.Fatal("expected ok=false when marker missing")
	}
}
