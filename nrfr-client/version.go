package main

import (
	"strconv"
	"strings"
)

// defaultAppVersion 本地开发或无 -ldflags 构建时的兜底版本号，
// 与根目录 gradle.properties 的 APP_VERSION_NAME / wails.json 的 productVersion 保持同步。
const defaultAppVersion = "1.3.0"

// appVersion 版本号由 CI 通过 -ldflags "-X main.appVersion=..." 注入。
var appVersion = defaultAppVersion

// resolvedAppVersion 返回实际用于展示和比较的版本号。
// 未注入 ldflags（仍为默认值 "0.0.0" 或空）时回退到 defaultAppVersion，
// 避免本地开发构建显示 0.0.0 导致“永远需要更新”。
func resolvedAppVersion() string {
	v := strings.TrimSpace(appVersion)
	if v == "" || v == "0.0.0" || strings.EqualFold(v, "dev") {
		return defaultAppVersion
	}
	return strings.TrimPrefix(strings.TrimPrefix(v, "v"), "V")
}

type semverParts struct {
	core []int
	pre  []string
}

// parseSemver 解析形如 "v1.3.0-r12" / "1.3.0" / "1.3" 的版本号。
// 核心分段取前导数字（非法分段按 0 处理，不再静默忽略 strconv 错误），
// 预发布后缀按 '.' / '-' / '_' 拆分为标识符列表。
func parseSemver(raw string) semverParts {
	s := strings.TrimSpace(raw)
	s = strings.TrimPrefix(s, "v")
	s = strings.TrimPrefix(s, "V")
	if i := strings.IndexByte(s, '+'); i >= 0 {
		s = s[:i]
	}

	var pre []string
	if i := strings.IndexByte(s, '-'); i >= 0 {
		prePart := s[i+1:]
		s = s[:i]
		for _, p := range strings.FieldsFunc(prePart, func(r rune) bool {
			return r == '.' || r == '-' || r == '_'
		}) {
			if p != "" {
				pre = append(pre, p)
			}
		}
	}

	parts := strings.Split(s, ".")
	core := make([]int, 0, len(parts))
	for _, p := range parts {
		core = append(core, leadingInt(p))
	}
	if len(core) == 0 {
		core = []int{0}
	}
	return semverParts{core: core, pre: pre}
}

// leadingInt 取字符串开头的数字段；没有数字或溢出时返回 0。
func leadingInt(s string) int {
	s = strings.TrimSpace(s)
	end := 0
	for end < len(s) && s[end] >= '0' && s[end] <= '9' {
		end++
	}
	if end == 0 {
		return 0
	}
	n, err := strconv.Atoi(s[:end])
	if err != nil {
		return 0
	}
	return n
}

func allDigits(s string) bool {
	if s == "" {
		return false
	}
	for i := 0; i < len(s); i++ {
		if s[i] < '0' || s[i] > '9' {
			return false
		}
	}
	return true
}

// compareNumericStrings 比较两个纯数字字符串（忽略前导零），避免整数溢出。
func compareNumericStrings(a, b string) int {
	a = strings.TrimLeft(a, "0")
	b = strings.TrimLeft(b, "0")
	if len(a) != len(b) {
		if len(a) < len(b) {
			return -1
		}
		return 1
	}
	if a < b {
		return -1
	}
	if a > b {
		return 1
	}
	return 0
}

func lowerByte(c byte) byte {
	if c >= 'A' && c <= 'Z' {
		return c + ('a' - 'A')
	}
	return c
}

func isDigitByte(c byte) bool {
	return c >= '0' && c <= '9'
}

// naturalCompare 按“数字段数值比较、其余字符忽略大小写”的自然顺序比较。
func naturalCompare(a, b string) int {
	i, j := 0, 0
	for i < len(a) && j < len(b) {
		ca, cb := a[i], b[j]
		if isDigitByte(ca) && isDigitByte(cb) {
			si, sj := i, j
			for i < len(a) && isDigitByte(a[i]) {
				i++
			}
			for j < len(b) && isDigitByte(b[j]) {
				j++
			}
			if c := compareNumericStrings(a[si:i], b[sj:j]); c != 0 {
				return c
			}
			continue
		}
		la, lb := lowerByte(ca), lowerByte(cb)
		if la != lb {
			if la < lb {
				return -1
			}
			return 1
		}
		i++
		j++
	}
	if i < len(a) {
		return 1
	}
	if j < len(b) {
		return -1
	}
	return 0
}

// comparePreIdentifier 遵循 SemVer 预发布标识比较规则：
// 纯数字标识按数值比较且优先级低于字母数字标识；其余按自然顺序比较。
func comparePreIdentifier(a, b string) int {
	da, db := allDigits(a), allDigits(b)
	if da && db {
		return compareNumericStrings(a, b)
	}
	if da {
		return -1
	}
	if db {
		return 1
	}
	return naturalCompare(a, b)
}

// compareVersions 比较两个版本号：v1 < v2 返回 -1，相等返回 0，v1 > v2 返回 1。
// 规则：
//   - 忽略前缀 "v" 与 "+build" 元数据；
//   - 核心分段逐段数值比较，长度不足补 0（1.3 == 1.3.0）；
//   - 带 "-r12" 等预发布后缀的版本低于同核心的正式版本（1.3.0-r12 < 1.3.0）；
//   - 两个预发布版本按标识逐段比较（1.3.0-r9 < 1.3.0-r12，1.3.0-r12 < 1.3.0-r12.1）；
//   - 非法/非数字分段取前导数字，纯非法分段按 0 处理，不会 panic。
func compareVersions(v1, v2 string) int {
	a, b := parseSemver(v1), parseSemver(v2)

	n := len(a.core)
	if len(b.core) > n {
		n = len(b.core)
	}
	for i := 0; i < n; i++ {
		x, y := 0, 0
		if i < len(a.core) {
			x = a.core[i]
		}
		if i < len(b.core) {
			y = b.core[i]
		}
		if x < y {
			return -1
		}
		if x > y {
			return 1
		}
	}

	// 预发布版本低于同核心的正式版本
	if len(a.pre) == 0 && len(b.pre) == 0 {
		return 0
	}
	if len(a.pre) == 0 {
		return 1
	}
	if len(b.pre) == 0 {
		return -1
	}

	m := len(a.pre)
	if len(b.pre) < m {
		m = len(b.pre)
	}
	for i := 0; i < m; i++ {
		if c := comparePreIdentifier(a.pre[i], b.pre[i]); c != 0 {
			return c
		}
	}
	if len(a.pre) < len(b.pre) {
		return -1
	}
	if len(a.pre) > len(b.pre) {
		return 1
	}
	return 0
}
