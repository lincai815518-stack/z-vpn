package core

import (
	"encoding/json"
	"net/netip"
	"slices"
	"strings"
)

const (
	IntranetTunnelCIDR = "10.66.66.0/24"
	TagProxy           = "proxy-out"
	TagDirect          = "direct"
	cnDNSServer        = "223.5.5.5"
	fallbackRemoteDNS  = "1.1.1.1"
	defaultDesktopMTU  = 1400
)

type SingBoxBuildOptions struct {
	Node          *ParsedNodeConfig
	Mode          ProxyMode
	RunMode       RunMode
	MixedPort     int
	GeositeCNPath string
	GeoipCNPath   string
}

func BuildSingBoxConfig(opts SingBoxBuildOptions) (string, error) {
	node := opts.Node
	wg := node.WireGuard
	hasIPv6 := wg != nil && wg.HasIPv6Address()
	tunMTU := defaultDesktopMTU
	if wg != nil && wg.MTU > 0 {
		tunMTU = wg.MTU
	}
	endpointHost := node.ServerHost
	endpointKind := classifyHost(endpointHost)
	dnsStrategy := "ipv4_only"
	if hasIPv6 {
		dnsStrategy = "prefer_ipv4"
	}

	// 1. DNS
	dnsServers := []map[string]any{
		{"tag": "dns-local", "type": "local"},
	}
	if opts.Mode == ProxyModeSmart {
		dnsServers = append(dnsServers, map[string]any{
			"tag":    "dns-cn",
			"type":   "udp",
			"server": cnDNSServer,
		})
	}
	if wg != nil {
		dnsServers = append(dnsServers, map[string]any{
			"tag":    "dns-remote",
			"type":   "udp",
			"server": selectRemoteDNS(wg),
			"detour": TagProxy,
		})
	} else {
		dnsServers = append(dnsServers, map[string]any{
			"tag":    "dns-remote",
			"type":   "https",
			"server": fallbackRemoteDNS,
			"detour": TagProxy,
		})
	}

	var dnsRules []map[string]any
	if endpointKind == hostDomain {
		dnsRules = append(dnsRules, map[string]any{
			"domain": []string{endpointHost},
			"server": "dns-local",
		})
	}
	if opts.Mode == ProxyModeSmart {
		dnsRules = append(dnsRules, map[string]any{
			"rule_set": "geosite-cn",
			"server":   "dns-cn",
		})
	}

	dnsObj := map[string]any{
		"servers":  dnsServers,
		"final":    "dns-remote",
		"strategy": dnsStrategy,
	}
	if len(dnsRules) > 0 {
		dnsObj["rules"] = dnsRules
	}

	// 2. Inbounds: always expose local mixed (HTTP+SOCKS5) proxy; add TUN inbound when RunMode == tun
	mixedPort := opts.MixedPort
	if mixedPort <= 0 {
		mixedPort = 7890
	}
	inbounds := []map[string]any{
		{
			"type":        "mixed",
			"tag":         "mixed-in",
			"listen":      "127.0.0.1",
			"listen_port": mixedPort,
		},
	}

	if opts.RunMode == RunModeTun {
		tunAddresses := []string{"172.19.0.1/30"}
		if hasIPv6 {
			tunAddresses = append(tunAddresses, "fdfe:dcba:9876::1/126")
		}
		tunExcludes := []string{
			"192.168.0.0/16",
			"169.254.0.0/16",
			"224.0.0.0/4",
			"255.255.255.255/32",
		}
		if hasIPv6 {
			tunExcludes = append(tunExcludes, "fe80::/10", "ff00::/8")
		}
		switch endpointKind {
		case hostIPv4:
			tunExcludes = append(tunExcludes, endpointHost+"/32")
		case hostIPv6:
			if hasIPv6 {
				tunExcludes = append(tunExcludes, endpointHost+"/128")
			}
		}

		inbounds = append(inbounds, map[string]any{
			"type":                  "tun",
			"tag":                   "tun-in",
			"interface_name":        "z-tun",
			"address":               tunAddresses,
			"mtu":                   tunMTU,
			"auto_route":            true,
			"strict_route":          true,
			"stack":                 "gvisor",
			"route_exclude_address": tunExcludes,
		})
	}

	// 3. Endpoints (WireGuard) & Outbounds
	outbounds := []map[string]any{
		{"type": "direct", "tag": TagDirect},
	}
	root := map[string]any{
		"log": map[string]any{
			"level":     "warn",
			"timestamp": true,
		},
		"dns":      dnsObj,
		"inbounds": inbounds,
	}

	if wg != nil {
		effectiveAllowed := append([]string(nil), wg.AllowedIPs...)
		if !slices.Contains(effectiveAllowed, "0.0.0.0/0") && !slices.Contains(effectiveAllowed, IntranetTunnelCIDR) {
			effectiveAllowed = append(effectiveAllowed, IntranetTunnelCIDR)
		}
		peer := map[string]any{
			"address":                       wg.EndpointHost,
			"port":                          wg.EndpointPort,
			"public_key":                    wg.PublicKey,
			"allowed_ips":                   effectiveAllowed,
			"persistent_keepalive_interval": wg.PersistentKeepalive,
		}
		if wg.PresharedKey != "" {
			peer["pre_shared_key"] = wg.PresharedKey
		}
		root["endpoints"] = []map[string]any{
			{
				"type":        "wireguard",
				"tag":         TagProxy,
				"system":      false,
				"mtu":         wg.MTU,
				"address":     wg.Addresses,
				"private_key": wg.PrivateKey,
				"peers":       []map[string]any{peer},
			},
		}
	} else if node.Outbound != nil {
		cloned := make(map[string]any, len(node.Outbound))
		for k, v := range node.Outbound {
			cloned[k] = v
		}
		cloned["tag"] = TagProxy
		outbounds = append(outbounds, cloned)
	}
	root["outbounds"] = outbounds

	// 4. Route rules (anti-loop -> 10.66.66.0/24 intranet -> private LAN -> CN rule_set -> final proxy)
	routeRules := []map[string]any{
		{"action": "sniff"},
		{"protocol": "dns", "action": "hijack-dns"},
	}
	switch endpointKind {
	case hostIPv4:
		routeRules = append(routeRules, map[string]any{
			"ip_cidr":  []string{endpointHost + "/32"},
			"outbound": TagDirect,
		})
	case hostIPv6:
		routeRules = append(routeRules, map[string]any{
			"ip_cidr":  []string{endpointHost + "/128"},
			"outbound": TagDirect,
		})
	case hostDomain:
		routeRules = append(routeRules, map[string]any{
			"domain":   []string{endpointHost},
			"outbound": TagDirect,
		})
	}

	routeRules = append(routeRules,
		map[string]any{
			"ip_cidr":  []string{IntranetTunnelCIDR},
			"outbound": TagProxy,
		},
		map[string]any{
			"ip_is_private": true,
			"outbound":      TagDirect,
		},
	)

	routeObj := map[string]any{
		"auto_detect_interface":   true,
		"default_domain_resolver": "dns-local",
		"final":                   TagProxy,
	}
	if opts.Mode == ProxyModeSmart {
		routeObj["rule_set"] = []map[string]any{
			{
				"tag":    "geosite-cn",
				"type":   "local",
				"format": "binary",
				"path":   opts.GeositeCNPath,
			},
			{
				"tag":    "geoip-cn",
				"type":   "local",
				"format": "binary",
				"path":   opts.GeoipCNPath,
			},
		}
		routeRules = append(routeRules, map[string]any{
			"rule_set": []string{"geosite-cn", "geoip-cn"},
			"outbound": TagDirect,
		})
	}
	routeObj["rules"] = routeRules
	root["route"] = routeObj

	b, err := json.MarshalIndent(root, "", "  ")
	if err != nil {
		return "", err
	}
	return string(b), nil
}

type hostKind int

const (
	hostIPv4 hostKind = iota
	hostIPv6
	hostDomain
)

func classifyHost(raw string) hostKind {
	clean := strings.TrimSuffix(strings.TrimPrefix(strings.TrimSpace(raw), "["), "]")
	addr, err := netip.ParseAddr(clean)
	if err != nil {
		return hostDomain
	}
	if addr.Is4() {
		return hostIPv4
	}
	return hostIPv6
}

func selectRemoteDNS(wg *WireGuardConfig) string {
	for _, s := range wg.DNSServers {
		if classifyHost(s) == hostIPv4 {
			return s
		}
	}
	if wg.HasIPv6Address() {
		for _, s := range wg.DNSServers {
			if classifyHost(s) == hostIPv6 {
				return s
			}
		}
	}
	return fallbackRemoteDNS
}
