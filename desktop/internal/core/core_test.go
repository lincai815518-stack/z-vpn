package core

import (
	"encoding/base64"
	"encoding/json"
	"os"
	"os/exec"
	"path/filepath"
	"strings"
	"testing"
)

const sampleWG = `# Name: 日本
[Interface]
PrivateKey = AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=
Address = 10.66.66.2/32
DNS = 1.1.1.1, 8.8.8.8
MTU = 1380

[Peer]
PublicKey = BBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBBB=
PresharedKey = CCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCCC=
Endpoint = 203.0.113.10:51820
AllowedIPs = 0.0.0.0/0, ::/0
PersistentKeepalive = 20`

func rulePaths(t *testing.T) (string, string) {
	t.Helper()
	geosite, err := filepath.Abs(filepath.Join("..", "..", "..", "app", "src", "main", "assets", "rules", "geosite-cn.srs"))
	if err != nil {
		t.Fatal(err)
	}
	geoip, err := filepath.Abs(filepath.Join("..", "..", "..", "app", "src", "main", "assets", "rules", "geoip-cn.srs"))
	if err != nil {
		t.Fatal(err)
	}
	return geosite, geoip
}

func validateWithSingBox(t *testing.T, configJSON string) {
	t.Helper()
	bin := os.Getenv("SING_BOX_CHECK_BIN")
	if bin == "" {
		return
	}
	tmp := filepath.Join(t.TempDir(), "check.json")
	if err := os.WriteFile(tmp, []byte(configJSON), 0o600); err != nil {
		t.Fatal(err)
	}
	out, err := exec.Command(bin, "check", "-c", tmp).CombinedOutput()
	if err != nil {
		t.Fatalf("sing-box check failed: %v\n%s", err, string(out))
	}
	if strings.Contains(strings.ToLower(string(out)), "deprecated") {
		t.Fatalf("sing-box check emitted deprecation warning:\n%s", string(out))
	}
}

func TestWireGuardSystemProxyAndTunConfigs(t *testing.T) {
	parsed, err := ParseNode(sampleWG, true)
	if err != nil {
		t.Fatalf("ParseNode failed: %v", err)
	}
	if parsed.SuggestedName != "日本" || parsed.ServerHost != "203.0.113.10" || parsed.ServerPort != 51820 {
		t.Fatalf("unexpected parsed WG: %+v", parsed)
	}

	geosite, geoip := rulePaths(t)

	for _, runMode := range []RunMode{RunModeSystemProxy, RunModeTun} {
		for _, proxyMode := range []ProxyMode{ProxyModeSmart, ProxyModeGlobal} {
			cfg, err := BuildSingBoxConfig(SingBoxBuildOptions{
				Node:          parsed,
				Mode:          proxyMode,
				RunMode:       runMode,
				MixedPort:     7890,
				GeositeCNPath: geosite,
				GeoipCNPath:   geoip,
			})
			if err != nil {
				t.Fatalf("BuildSingBoxConfig(%s, %s) failed: %v", runMode, proxyMode, err)
			}

			var m map[string]any
			if err := json.Unmarshal([]byte(cfg), &m); err != nil {
				t.Fatalf("invalid json: %v", err)
			}
			inbounds := m["inbounds"].([]any)
			if runMode == RunModeSystemProxy && len(inbounds) != 1 {
				t.Fatalf("expected 1 inbound in system_proxy mode, got %d", len(inbounds))
			}
			if runMode == RunModeTun && len(inbounds) != 2 {
				t.Fatalf("expected 2 inbounds in tun mode, got %d", len(inbounds))
			}
			validateWithSingBox(t, cfg)
		}
	}
}

func TestShareLinksAllProtocols(t *testing.T) {
	geosite, geoip := rulePaths(t)
	ssSip := "ss://" + base64.RawURLEncoding.EncodeToString([]byte("aes-256-gcm:pass123")) + "@198.51.100.2:8388#HK-SS"
	ssLegacy := "ss://" + base64.StdEncoding.EncodeToString([]byte("chacha20-ietf-poly1305:legacy@198.51.100.3:9000")) + "#Legacy-SS"

	links := []struct {
		uri      string
		protocol NodeProtocol
	}{
		{
			uri:      "vless://11111111-2222-3333-4444-555555555555@jp.example.com:443?encryption=none&flow=xtls-rprx-vision&security=reality&sni=www.microsoft.com&fp=chrome&pbk=AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA&sid=1234abcd&type=tcp#JP-VLESS",
			protocol: ProtocolVLESS,
		},
		{
			uri:      "trojan://secret@sg.example.com:443?security=tls&sni=sg.example.com&type=ws&path=%2Fws&host=sg.example.com#SG-Trojan",
			protocol: ProtocolTrojan,
		},
		{
			uri:      ssSip,
			protocol: ProtocolShadowsocks,
		},
		{
			uri:      ssLegacy,
			protocol: ProtocolShadowsocks,
		},
		{
			uri:      "hy2://hy2pass@us.example.com:8443?sni=us.example.com&obfs=salamander&obfs-password=obfs123&insecure=0#US-Hy2",
			protocol: ProtocolHysteria2,
		},
	}

	for _, tc := range links {
		parsed, err := ParseShareLink(tc.uri)
		if err != nil {
			t.Fatalf("ParseShareLink(%s) failed: %v", tc.uri, err)
		}
		if parsed.Protocol != tc.protocol {
			t.Fatalf("expected %s, got %s", tc.protocol, parsed.Protocol)
		}
		cfg, err := BuildSingBoxConfig(SingBoxBuildOptions{
			Node:          parsed,
			Mode:          ProxyModeSmart,
			RunMode:       RunModeSystemProxy,
			MixedPort:     7890,
			GeositeCNPath: geosite,
			GeoipCNPath:   geoip,
		})
		if err != nil {
			t.Fatalf("BuildSingBoxConfig failed: %v", err)
		}
		validateWithSingBox(t, cfg)
	}
}

func TestStorePersistenceCRUD(t *testing.T) {
	dir := t.TempDir()
	s, err := NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	n1, err := s.AddNode("日本", sampleWG, true)
	if err != nil {
		t.Fatal(err)
	}
	if s.Snapshot().SelectedNodeID != n1.ID {
		t.Fatalf("first node should be auto-selected")
	}
	if _, err := s.RenameNode(n1.ID, "日本主节点"); err != nil {
		t.Fatal(err)
	}
	if err := s.SetProxyMode(ProxyModeGlobal); err != nil {
		t.Fatal(err)
	}
	if err := s.SetRunMode(RunModeTun); err != nil {
		t.Fatal(err)
	}

	// Reload from disk
	s2, err := NewStore(dir)
	if err != nil {
		t.Fatal(err)
	}
	snap := s2.Snapshot()
	if len(snap.Nodes) != 1 || snap.Nodes[0].Name != "日本主节点" || snap.ProxyMode != ProxyModeGlobal || snap.RunMode != RunModeTun {
		t.Fatalf("unexpected reloaded snapshot: %+v", snap)
	}
}
