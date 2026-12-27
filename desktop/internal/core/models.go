package core

import (
	"fmt"
	"strings"
)

type ProxyMode string

const (
	ProxyModeSmart  ProxyMode = "smart"
	ProxyModeGlobal ProxyMode = "global"
)

func ParseProxyMode(v string) ProxyMode {
	if strings.EqualFold(strings.TrimSpace(v), string(ProxyModeGlobal)) {
		return ProxyModeGlobal
	}
	return ProxyModeSmart
}

type RunMode string

const (
	RunModeSystemProxy RunMode = "system_proxy"
	RunModeTun         RunMode = "tun"
)

func ParseRunMode(v string) RunMode {
	if strings.EqualFold(strings.TrimSpace(v), string(RunModeTun)) {
		return RunModeTun
	}
	return RunModeSystemProxy
}

type NodeProtocol string

const (
	ProtocolWireGuard   NodeProtocol = "wireguard"
	ProtocolVLESS       NodeProtocol = "vless"
	ProtocolTrojan      NodeProtocol = "trojan"
	ProtocolShadowsocks NodeProtocol = "shadowsocks"
	ProtocolHysteria2   NodeProtocol = "hysteria2"
)

func (p NodeProtocol) DisplayName() string {
	switch p {
	case ProtocolWireGuard:
		return "WireGuard"
	case ProtocolVLESS:
		return "VLESS"
	case ProtocolTrojan:
		return "Trojan"
	case ProtocolShadowsocks:
		return "SS"
	case ProtocolHysteria2:
		return "Hysteria2"
	default:
		return "WireGuard"
	}
}

func (p NodeProtocol) IsUDPBased() bool {
	return p == ProtocolWireGuard || p == ProtocolHysteria2
}

type WireGuardConfig struct {
	PrivateKey          string   `json:"privateKey"`
	Addresses           []string `json:"addresses"`
	DNSServers          []string `json:"dnsServers"`
	MTU                 int      `json:"mtu"`
	PublicKey           string   `json:"publicKey"`
	PresharedKey        string   `json:"presharedKey,omitempty"`
	EndpointHost        string   `json:"endpointHost"`
	EndpointPort        int      `json:"endpointPort"`
	AllowedIPs          []string `json:"allowedIps"`
	PersistentKeepalive int      `json:"persistentKeepalive"`
	SuggestedName       string   `json:"suggestedName,omitempty"`
}

func (w WireGuardConfig) HasIPv6Address() bool {
	for _, a := range w.Addresses {
		if strings.Contains(a, ":") {
			return true
		}
	}
	return false
}

type ParsedNodeConfig struct {
	Protocol      NodeProtocol
	ServerHost    string
	ServerPort    int
	SuggestedName string
	WireGuard     *WireGuardConfig
	Outbound      map[string]any
}

type ProxyNode struct {
	ID          string       `json:"id"`
	Name        string       `json:"name"`
	Protocol    NodeProtocol `json:"protocol"`
	RawContent  string       `json:"rawContent"`
	ServerHost  string       `json:"serverHost"`
	ServerPort  int          `json:"serverPort"`
	CreatedAtMs int64        `json:"createdAtMs"`
}

func (n ProxyNode) EndpointDisplay() string {
	if strings.Contains(n.ServerHost, ":") && !strings.HasPrefix(n.ServerHost, "[") {
		return fmt.Sprintf("[%s]:%d", n.ServerHost, n.ServerPort)
	}
	return fmt.Sprintf("%s:%d", n.ServerHost, n.ServerPort)
}

type AppConfig struct {
	Nodes          []ProxyNode `json:"nodes"`
	SelectedNodeID string      `json:"selectedNodeId"`
	ProxyMode      ProxyMode   `json:"proxyMode"`
	RunMode        RunMode     `json:"runMode"`
}

func (c AppConfig) SelectedNode() *ProxyNode {
	for i := range c.Nodes {
		if c.Nodes[i].ID == c.SelectedNodeID {
			return &c.Nodes[i]
		}
	}
	if len(c.Nodes) > 0 {
		return &c.Nodes[0]
	}
	return nil
}
