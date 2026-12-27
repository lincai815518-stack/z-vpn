package core

import (
	"encoding/base64"
	"errors"
	"fmt"
	"strconv"
	"strings"
)

const (
	defaultWireGuardMTU       = 1280
	defaultWireGuardKeepalive = 25
)

func ParseWireGuard(rawText string) (*WireGuardConfig, error) {
	cleaned := strings.TrimSpace(strings.TrimPrefix(rawText, "\uFEFF"))
	if cleaned == "" {
		return nil, errors.New("配置内容为空，请粘贴或导入 WireGuard .conf 文件")
	}

	section := ""
	suggestedName := ""
	privateKey := ""
	var addresses []string
	var dnsServers []string
	mtu := 0

	publicKey := ""
	presharedKey := ""
	endpointRaw := ""
	var allowedIPs []string
	keepalive := 0

	for _, rawLine := range strings.Split(cleaned, "\n") {
		trimmed := strings.TrimSpace(rawLine)
		if trimmed == "" {
			continue
		}
		if strings.HasPrefix(trimmed, "#") || strings.HasPrefix(trimmed, ";") {
			if suggestedName == "" && section == "" {
				comment := strings.TrimSpace(trimmed[1:])
				if len(comment) >= 5 && strings.EqualFold(comment[:5], "name:") {
					if candidate := strings.TrimSpace(comment[5:]); candidate != "" {
						suggestedName = candidate
					}
				}
			}
			continue
		}

		noComment := strings.TrimSpace(stripInlineComment(trimmed))
		if noComment == "" {
			continue
		}
		if strings.HasPrefix(noComment, "[") && strings.HasSuffix(noComment, "]") {
			section = strings.ToLower(strings.TrimSpace(noComment[1 : len(noComment)-1]))
			continue
		}

		eqIdx := strings.IndexByte(noComment, '=')
		if eqIdx <= 0 {
			continue
		}
		key := strings.ToLower(strings.TrimSpace(noComment[:eqIdx]))
		value := strings.TrimSpace(noComment[eqIdx+1:])
		if value == "" {
			continue
		}

		switch section {
		case "interface":
			switch key {
			case "privatekey":
				privateKey = value
			case "address":
				for _, item := range splitCSV(value) {
					addresses = append(addresses, normalizeCIDR(item))
				}
			case "dns":
				dnsServers = append(dnsServers, splitCSV(value)...)
			case "mtu":
				parsed, err := strconv.Atoi(value)
				if err != nil {
					return nil, fmt.Errorf("MTU 格式不正确：%s", value)
				}
				if parsed < 576 || parsed > 9000 {
					return nil, fmt.Errorf("MTU 数值超出合理范围（576-9000）：%d", parsed)
				}
				mtu = parsed
			}
		case "peer":
			switch key {
			case "publickey":
				publicKey = value
			case "presharedkey":
				presharedKey = value
			case "endpoint":
				endpointRaw = value
			case "allowedips":
				for _, item := range splitCSV(value) {
					allowedIPs = append(allowedIPs, normalizeCIDR(item))
				}
			case "persistentkeepalive":
				if parsed, err := strconv.Atoi(value); err == nil && parsed >= 0 {
					keepalive = parsed
				}
			}
		}
	}

	if privateKey == "" {
		return nil, errors.New("缺少 [Interface] 中的 PrivateKey")
	}
	if !isValidWireGuardKey(privateKey) {
		return nil, errors.New("PrivateKey 格式无效（应为 32 字节 Base64 密钥）")
	}
	if len(addresses) == 0 {
		return nil, errors.New("缺少 [Interface] 中的 Address")
	}
	if publicKey == "" {
		return nil, errors.New("缺少 [Peer] 中的 PublicKey")
	}
	if !isValidWireGuardKey(publicKey) {
		return nil, errors.New("PublicKey 格式无效（应为 32 字节 Base64 密钥）")
	}
	if presharedKey != "" && !isValidWireGuardKey(presharedKey) {
		return nil, errors.New("PresharedKey 格式无效（应为 32 字节 Base64 密钥）")
	}
	if endpointRaw == "" {
		return nil, errors.New("缺少 [Peer] 中的 Endpoint")
	}
	host, port, ok := parseHostPort(endpointRaw)
	if !ok {
		return nil, errors.New("Endpoint 格式无效，应为 IP:端口 或 域名:端口")
	}

	if len(allowedIPs) == 0 {
		allowedIPs = []string{"0.0.0.0/0", "::/0"}
	} else {
		allowedIPs = uniqueStrings(allowedIPs)
	}
	if mtu == 0 {
		mtu = defaultWireGuardMTU
	}
	if keepalive <= 0 {
		keepalive = defaultWireGuardKeepalive
	}

	return &WireGuardConfig{
		PrivateKey:          privateKey,
		Addresses:           uniqueStrings(addresses),
		DNSServers:          uniqueStrings(dnsServers),
		MTU:                 mtu,
		PublicKey:           publicKey,
		PresharedKey:        presharedKey,
		EndpointHost:        host,
		EndpointPort:        port,
		AllowedIPs:          allowedIPs,
		PersistentKeepalive: keepalive,
		SuggestedName:       suggestedName,
	}, nil
}

func stripInlineComment(line string) string {
	hashIdx := strings.IndexByte(line, '#')
	semiIdx := strings.IndexByte(line, ';')
	cut := -1
	if hashIdx >= 0 && semiIdx >= 0 {
		if hashIdx < semiIdx {
			cut = hashIdx
		} else {
			cut = semiIdx
		}
	} else if hashIdx >= 0 {
		cut = hashIdx
	} else if semiIdx >= 0 {
		cut = semiIdx
	}
	if cut >= 0 {
		return line[:cut]
	}
	return line
}

func splitCSV(value string) []string {
	parts := strings.Split(value, ",")
	out := make([]string, 0, len(parts))
	for _, p := range parts {
		if t := strings.TrimSpace(p); t != "" {
			out = append(out, t)
		}
	}
	return out
}

func normalizeCIDR(raw string) string {
	if strings.Contains(raw, "/") {
		return raw
	}
	if strings.Contains(raw, ":") {
		return raw + "/128"
	}
	return raw + "/32"
}

func parseHostPort(raw string) (string, int, bool) {
	trimmed := strings.TrimSpace(raw)
	var host, portStr string
	if strings.HasPrefix(trimmed, "[") {
		closeIdx := strings.IndexByte(trimmed, ']')
		if closeIdx < 0 || closeIdx+2 >= len(trimmed) || trimmed[closeIdx+1] != ':' {
			return "", 0, false
		}
		host = strings.TrimSpace(trimmed[1:closeIdx])
		portStr = strings.TrimSpace(trimmed[closeIdx+2:])
	} else {
		lastColon := strings.LastIndexByte(trimmed, ':')
		if lastColon <= 0 || lastColon == len(trimmed)-1 {
			return "", 0, false
		}
		host = strings.TrimSpace(trimmed[:lastColon])
		portStr = strings.TrimSpace(trimmed[lastColon+1:])
		if strings.Contains(host, ":") {
			return "", 0, false
		}
	}
	port, err := strconv.Atoi(portStr)
	if err != nil || host == "" || port < 1 || port > 65535 {
		return "", 0, false
	}
	return host, port, true
}

func isValidWireGuardKey(key string) bool {
	decoded, err := base64.StdEncoding.DecodeString(key)
	return err == nil && len(decoded) == 32
}

func uniqueStrings(items []string) []string {
	seen := make(map[string]struct{}, len(items))
	out := make([]string, 0, len(items))
	for _, s := range items {
		if _, exists := seen[s]; !exists {
			seen[s] = struct{}{}
			out = append(out, s)
		}
	}
	return out
}
