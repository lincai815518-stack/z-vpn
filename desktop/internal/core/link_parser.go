package core

import (
	"encoding/base64"
	"errors"
	"net/url"
	"strings"
)

func ParseShareLink(rawInput string) (*ParsedNodeConfig, error) {
	link := strings.TrimSpace(rawInput)
	if link == "" {
		return nil, errors.New("节点链接为空，请粘贴分享链接")
	}
	idx := strings.Index(link, "://")
	if idx <= 0 {
		return nil, errors.New("暂不支持该链接格式，支持 vless://、trojan://、ss://、hysteria2://")
	}
	scheme := strings.ToLower(link[:idx])
	switch scheme {
	case "vless":
		return parseVless(link)
	case "trojan":
		return parseTrojan(link)
	case "ss":
		return parseShadowsocks(link)
	case "hysteria2", "hy2":
		return parseHysteria2(link)
	default:
		return nil, errors.New("暂不支持该链接格式，支持 vless://、trojan://、ss://、hysteria2://")
	}
}

func ParseNode(raw string, isWireGuard bool) (*ParsedNodeConfig, error) {
	if isWireGuard {
		wg, err := ParseWireGuard(raw)
		if err != nil {
			return nil, err
		}
		return &ParsedNodeConfig{
			Protocol:      ProtocolWireGuard,
			ServerHost:    wg.EndpointHost,
			ServerPort:    wg.EndpointPort,
			SuggestedName: wg.SuggestedName,
			WireGuard:     wg,
		}, nil
	}
	return ParseShareLink(raw)
}

func ParseNodeAuto(raw string) (*ParsedNodeConfig, error) {
	trimmed := strings.TrimSpace(raw)
	lower := strings.ToLower(trimmed)
	if strings.HasPrefix(lower, "vless://") ||
		strings.HasPrefix(lower, "trojan://") ||
		strings.HasPrefix(lower, "ss://") ||
		strings.HasPrefix(lower, "hysteria2://") ||
		strings.HasPrefix(lower, "hy2://") {
		return ParseShareLink(trimmed)
	}
	return ParseNode(trimmed, true)
}

type uriParts struct {
	userInfo string
	host     string
	port     int
	params   map[string]string
	fragment string
}

func parseStandardURI(link string) (*uriParts, bool) {
	idx := strings.Index(link, "://")
	if idx < 0 {
		return nil, false
	}
	afterScheme := link[idx+3:]
	if afterScheme == "" {
		return nil, false
	}

	fragment := ""
	withoutFragment := afterScheme
	if hashIdx := strings.IndexByte(afterScheme, '#'); hashIdx >= 0 {
		fragment = urlDecode(afterScheme[hashIdx+1:])
		withoutFragment = afterScheme[:hashIdx]
	}

	queryRaw := ""
	authorityAndPath := withoutFragment
	if qIdx := strings.IndexByte(withoutFragment, '?'); qIdx >= 0 {
		queryRaw = withoutFragment[qIdx+1:]
		authorityAndPath = withoutFragment[:qIdx]
	}

	authority := authorityAndPath
	if slashIdx := strings.IndexByte(authorityAndPath, '/'); slashIdx >= 0 {
		authority = authorityAndPath[:slashIdx]
	}

	atIdx := strings.LastIndexByte(authority, '@')
	if atIdx <= 0 {
		return nil, false
	}
	userInfo := urlDecode(authority[:atIdx])
	host, port, ok := parseHostPort(authority[atIdx+1:])
	if !ok {
		return nil, false
	}

	params := make(map[string]string)
	if queryRaw != "" {
		for _, pair := range strings.Split(queryRaw, "&") {
			if strings.TrimSpace(pair) == "" {
				continue
			}
			if eqIdx := strings.IndexByte(pair, '='); eqIdx > 0 {
				k := urlDecode(pair[:eqIdx])
				v := urlDecode(pair[eqIdx+1:])
				params[k] = v
			}
		}
	}

	return &uriParts{
		userInfo: userInfo,
		host:     host,
		port:     port,
		params:   params,
		fragment: strings.TrimSpace(fragment),
	}, true
}

func parseVless(link string) (*ParsedNodeConfig, error) {
	parts, ok := parseStandardURI(link)
	if !ok {
		return nil, errors.New("VLESS 链接格式无效")
	}
	if strings.TrimSpace(parts.userInfo) == "" {
		return nil, errors.New("VLESS 链接缺少用户 UUID")
	}

	outbound := map[string]any{
		"type":            "vless",
		"tag":             TagProxy,
		"server":          parts.host,
		"server_port":     parts.port,
		"uuid":            parts.userInfo,
		"packet_encoding": "xudp",
	}
	if flow := strings.TrimSpace(parts.params["flow"]); flow != "" {
		outbound["flow"] = flow
	}
	security := strings.ToLower(strings.TrimSpace(parts.params["security"]))
	if security == "tls" || security == "reality" {
		tlsObj, err := buildTLSObject(parts.host, parts.params, security == "reality")
		if err != nil {
			return nil, err
		}
		outbound["tls"] = tlsObj
	}
	if transport := buildTransportObject(parts.params); transport != nil {
		outbound["transport"] = transport
	}

	return &ParsedNodeConfig{
		Protocol:      ProtocolVLESS,
		ServerHost:    parts.host,
		ServerPort:    parts.port,
		SuggestedName: parts.fragment,
		Outbound:      outbound,
	}, nil
}

func parseTrojan(link string) (*ParsedNodeConfig, error) {
	parts, ok := parseStandardURI(link)
	if !ok {
		return nil, errors.New("Trojan 链接格式无效")
	}
	if strings.TrimSpace(parts.userInfo) == "" {
		return nil, errors.New("Trojan 链接缺少密码")
	}

	outbound := map[string]any{
		"type":        "trojan",
		"tag":         TagProxy,
		"server":      parts.host,
		"server_port": parts.port,
		"password":    parts.userInfo,
	}
	security := strings.ToLower(strings.TrimSpace(parts.params["security"]))
	if security != "none" {
		tlsObj, err := buildTLSObject(parts.host, parts.params, security == "reality")
		if err != nil {
			return nil, err
		}
		outbound["tls"] = tlsObj
	}
	if transport := buildTransportObject(parts.params); transport != nil {
		outbound["transport"] = transport
	}

	return &ParsedNodeConfig{
		Protocol:      ProtocolTrojan,
		ServerHost:    parts.host,
		ServerPort:    parts.port,
		SuggestedName: parts.fragment,
		Outbound:      outbound,
	}, nil
}

func parseShadowsocks(link string) (*ParsedNodeConfig, error) {
	withoutScheme := link[strings.Index(link, "://")+3:]
	fragment := ""
	mainPart := withoutScheme
	if hashIdx := strings.IndexByte(withoutScheme, '#'); hashIdx >= 0 {
		fragment = strings.TrimSpace(urlDecode(withoutScheme[hashIdx+1:]))
		mainPart = withoutScheme[:hashIdx]
	}
	if qIdx := strings.IndexByte(mainPart, '?'); qIdx >= 0 {
		mainPart = mainPart[:qIdx]
	}

	var method, password, host string
	var port int

	if strings.Contains(mainPart, "@") {
		atIdx := strings.LastIndexByte(mainPart, '@')
		userPart := mainPart[:atIdx]
		hostPortPart := mainPart[atIdx+1:]
		if slashIdx := strings.IndexByte(hostPortPart, '/'); slashIdx >= 0 {
			hostPortPart = hostPortPart[:slashIdx]
		}
		var decodedUser string
		if strings.Contains(userPart, ":") {
			decodedUser = urlDecode(userPart)
		} else {
			var ok bool
			decodedUser, ok = decodeBase64Flexible(userPart)
			if !ok {
				return nil, errors.New("Shadowsocks 密钥 Base64 解码失败")
			}
		}
		colonIdx := strings.IndexByte(decodedUser, ':')
		if colonIdx <= 0 {
			return nil, errors.New("Shadowsocks 缺少加密方式或密码")
		}
		method = strings.TrimSpace(decodedUser[:colonIdx])
		password = decodedUser[colonIdx+1:]
		var ok bool
		host, port, ok = parseHostPort(hostPortPart)
		if !ok {
			return nil, errors.New("Shadowsocks 服务器地址或端口无效")
		}
	} else {
		decoded, ok := decodeBase64Flexible(mainPart)
		if !ok {
			return nil, errors.New("Shadowsocks 链接 Base64 解码失败")
		}
		atIdx := strings.LastIndexByte(decoded, '@')
		if atIdx <= 0 {
			return nil, errors.New("Shadowsocks 链接格式无效")
		}
		userPart := decoded[:atIdx]
		hostPortPart := decoded[atIdx+1:]
		colonIdx := strings.IndexByte(userPart, ':')
		if colonIdx <= 0 {
			return nil, errors.New("Shadowsocks 缺少加密方式或密码")
		}
		method = strings.TrimSpace(userPart[:colonIdx])
		password = userPart[colonIdx+1:]
		host, port, ok = parseHostPort(hostPortPart)
		if !ok {
			return nil, errors.New("Shadowsocks 服务器地址或端口无效")
		}
	}

	if method == "" || password == "" {
		return nil, errors.New("Shadowsocks 加密方式或密码不能为空")
	}

	outbound := map[string]any{
		"type":        "shadowsocks",
		"tag":         TagProxy,
		"server":      host,
		"server_port": port,
		"method":      method,
		"password":    password,
	}
	return &ParsedNodeConfig{
		Protocol:      ProtocolShadowsocks,
		ServerHost:    host,
		ServerPort:    port,
		SuggestedName: fragment,
		Outbound:      outbound,
	}, nil
}

func parseHysteria2(link string) (*ParsedNodeConfig, error) {
	parts, ok := parseStandardURI(link)
	if !ok {
		return nil, errors.New("Hysteria2 链接格式无效")
	}
	if strings.TrimSpace(parts.userInfo) == "" {
		return nil, errors.New("Hysteria2 链接缺少认证密码")
	}

	outbound := map[string]any{
		"type":        "hysteria2",
		"tag":         TagProxy,
		"server":      parts.host,
		"server_port": parts.port,
		"password":    parts.userInfo,
	}

	obfsType := strings.TrimSpace(parts.params["obfs"])
	obfsPass := strings.TrimSpace(parts.params["obfs-password"])
	if strings.EqualFold(obfsType, "salamander") && obfsPass != "" {
		outbound["obfs"] = map[string]any{
			"type":     "salamander",
			"password": obfsPass,
		}
	}

	sni := strings.TrimSpace(parts.params["sni"])
	if sni == "" {
		sni = parts.host
	}
	tlsObj := map[string]any{
		"enabled":     true,
		"server_name": sni,
		"insecure":    isTruthy(parts.params["insecure"]) || isTruthy(parts.params["allowInsecure"]),
	}
	if alpn := splitCSV(parts.params["alpn"]); len(alpn) > 0 {
		tlsObj["alpn"] = alpn
	}
	outbound["tls"] = tlsObj

	return &ParsedNodeConfig{
		Protocol:      ProtocolHysteria2,
		ServerHost:    parts.host,
		ServerPort:    parts.port,
		SuggestedName: parts.fragment,
		Outbound:      outbound,
	}, nil
}

func buildTLSObject(defaultServerName string, params map[string]string, isReality bool) (map[string]any, error) {
	sni := strings.TrimSpace(params["sni"])
	if sni == "" {
		sni = strings.TrimSpace(params["peer"])
	}
	if sni == "" {
		sni = defaultServerName
	}

	tlsObj := map[string]any{
		"enabled":     true,
		"server_name": sni,
	}
	if isTruthy(params["allowInsecure"]) || isTruthy(params["insecure"]) {
		tlsObj["insecure"] = true
	}
	if alpn := splitCSV(params["alpn"]); len(alpn) > 0 {
		tlsObj["alpn"] = alpn
	}

	fp := strings.TrimSpace(params["fp"])
	if isReality {
		pbk := strings.TrimSpace(params["pbk"])
		if pbk == "" {
			return nil, errors.New("Reality 链接缺少 pbk（公钥）参数")
		}
		if fp == "" {
			fp = "chrome"
		}
		tlsObj["utls"] = map[string]any{
			"enabled":     true,
			"fingerprint": fp,
		}
		reality := map[string]any{
			"enabled":    true,
			"public_key": pbk,
		}
		if sid := strings.TrimSpace(params["sid"]); sid != "" {
			reality["short_id"] = sid
		}
		tlsObj["reality"] = reality
	} else if fp != "" {
		tlsObj["utls"] = map[string]any{
			"enabled":     true,
			"fingerprint": fp,
		}
	}
	return tlsObj, nil
}

func buildTransportObject(params map[string]string) map[string]any {
	t := strings.ToLower(strings.TrimSpace(params["type"]))
	path := strings.TrimSpace(params["path"])
	if path == "" {
		path = "/"
	}
	host := strings.TrimSpace(params["host"])

	switch t {
	case "ws":
		m := map[string]any{"type": "ws", "path": path}
		if host != "" {
			m["headers"] = map[string]any{"Host": host}
		}
		return m
	case "grpc":
		m := map[string]any{"type": "grpc"}
		svc := strings.TrimSpace(params["serviceName"])
		if svc == "" {
			svc = strings.TrimSpace(params["service_name"])
		}
		if svc != "" {
			m["service_name"] = svc
		}
		return m
	case "httpupgrade":
		m := map[string]any{"type": "httpupgrade", "path": path}
		if host != "" {
			m["host"] = host
		}
		return m
	case "http", "h2":
		m := map[string]any{"type": "http", "path": path}
		if host != "" {
			m["host"] = []string{host}
		}
		return m
	default:
		return nil
	}
}

func urlDecode(s string) string {
	if s == "" {
		return ""
	}
	decoded, err := url.QueryUnescape(strings.ReplaceAll(s, "+", "%2B"))
	if err != nil {
		return s
	}
	return decoded
}

func decodeBase64Flexible(raw string) (string, bool) {
	cleaned := strings.TrimSpace(raw)
	cleaned = strings.ReplaceAll(cleaned, "-", "+")
	cleaned = strings.ReplaceAll(cleaned, "_", "/")
	if mod := len(cleaned) % 4; mod != 0 {
		cleaned += strings.Repeat("=", 4-mod)
	}
	b, err := base64.StdEncoding.DecodeString(cleaned)
	if err != nil {
		return "", false
	}
	return string(b), true
}

func isTruthy(v string) bool {
	switch strings.ToLower(strings.TrimSpace(v)) {
	case "1", "true", "yes":
		return true
	default:
		return false
	}
}
