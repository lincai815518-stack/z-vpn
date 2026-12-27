package core

import (
	"crypto/rand"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"sync"
	"time"
)

const DefaultNodeName = "我的 VPS"

type Store struct {
	mu       sync.RWMutex
	filePath string
	cfg      AppConfig
}

func NewStore(dataDir string) (*Store, error) {
	if err := os.MkdirAll(dataDir, 0o755); err != nil {
		return nil, err
	}
	filePath := filepath.Join(dataDir, "config.json")
	s := &Store{
		filePath: filePath,
		cfg: AppConfig{
			Nodes:     []ProxyNode{},
			ProxyMode: ProxyModeSmart,
			RunMode:   RunModeSystemProxy,
		},
	}
	_ = s.load()
	return s, nil
}

func (s *Store) load() error {
	b, err := os.ReadFile(s.filePath)
	if err != nil {
		return err
	}
	var loaded AppConfig
	if err := json.Unmarshal(b, &loaded); err != nil {
		return err
	}
	if loaded.Nodes == nil {
		loaded.Nodes = []ProxyNode{}
	}
	loaded.ProxyMode = ParseProxyMode(string(loaded.ProxyMode))
	loaded.RunMode = ParseRunMode(string(loaded.RunMode))
	if loaded.SelectedNode() == nil && len(loaded.Nodes) > 0 {
		loaded.SelectedNodeID = loaded.Nodes[0].ID
	}
	s.cfg = loaded
	return nil
}

func (s *Store) saveLocked() error {
	b, err := json.MarshalIndent(s.cfg, "", "  ")
	if err != nil {
		return err
	}
	tmp := s.filePath + ".tmp"
	if err := os.WriteFile(tmp, b, 0o600); err != nil {
		return err
	}
	return os.Rename(tmp, s.filePath)
}

func (s *Store) Snapshot() AppConfig {
	s.mu.RLock()
	defer s.mu.RUnlock()
	copied := s.cfg
	copied.Nodes = append([]ProxyNode(nil), s.cfg.Nodes...)
	return copied
}

func (s *Store) AddNode(customName, rawContent string, isWireGuard bool) (ProxyNode, error) {
	parsed, err := ParseNode(rawContent, isWireGuard)
	if err != nil {
		return ProxyNode{}, err
	}
	finalName := strings.TrimSpace(customName)
	if finalName == "" {
		if parsed.SuggestedName != "" {
			finalName = parsed.SuggestedName
		} else if parsed.Protocol == ProtocolWireGuard {
			finalName = DefaultNodeName
		} else {
			finalName = parsed.Protocol.DisplayName() + " 节点"
		}
	}

	node := ProxyNode{
		ID:          newID(),
		Name:        finalName,
		Protocol:    parsed.Protocol,
		RawContent:  strings.TrimSpace(rawContent),
		ServerHost:  parsed.ServerHost,
		ServerPort:  parsed.ServerPort,
		CreatedAtMs: time.Now().UnixMilli(),
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	s.cfg.Nodes = append(s.cfg.Nodes, node)
	if s.cfg.SelectedNodeID == "" {
		s.cfg.SelectedNodeID = node.ID
	}
	if err := s.saveLocked(); err != nil {
		return ProxyNode{}, err
	}
	return node, nil
}

func (s *Store) UpdateNode(nodeID, customName, rawContent string, isWireGuard bool) (ProxyNode, error) {
	parsed, err := ParseNode(rawContent, isWireGuard)
	if err != nil {
		return ProxyNode{}, err
	}
	finalName := strings.TrimSpace(customName)
	if finalName == "" {
		if parsed.SuggestedName != "" {
			finalName = parsed.SuggestedName
		} else if parsed.Protocol == ProtocolWireGuard {
			finalName = DefaultNodeName
		} else {
			finalName = parsed.Protocol.DisplayName() + " 节点"
		}
	}

	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.cfg.Nodes {
		if s.cfg.Nodes[i].ID == nodeID {
			updated := s.cfg.Nodes[i]
			updated.Name = finalName
			updated.Protocol = parsed.Protocol
			updated.RawContent = strings.TrimSpace(rawContent)
			updated.ServerHost = parsed.ServerHost
			updated.ServerPort = parsed.ServerPort
			s.cfg.Nodes[i] = updated
			if err := s.saveLocked(); err != nil {
				return ProxyNode{}, err
			}
			return updated, nil
		}
	}
	return ProxyNode{}, errors.New("未找到该节点")
}

func (s *Store) RenameNode(nodeID, newName string) (ProxyNode, error) {
	trimmed := strings.TrimSpace(newName)
	if trimmed == "" {
		return ProxyNode{}, errors.New("节点名称不能为空")
	}
	s.mu.Lock()
	defer s.mu.Unlock()
	for i := range s.cfg.Nodes {
		if s.cfg.Nodes[i].ID == nodeID {
			s.cfg.Nodes[i].Name = trimmed
			if err := s.saveLocked(); err != nil {
				return ProxyNode{}, err
			}
			return s.cfg.Nodes[i], nil
		}
	}
	return ProxyNode{}, errors.New("未找到该节点")
}

func (s *Store) SelectNode(nodeID string) (ProxyNode, error) {
	s.mu.Lock()
	defer s.mu.Unlock()
	for _, n := range s.cfg.Nodes {
		if n.ID == nodeID {
			s.cfg.SelectedNodeID = n.ID
			if err := s.saveLocked(); err != nil {
				return ProxyNode{}, err
			}
			return n, nil
		}
	}
	return ProxyNode{}, errors.New("未找到该节点")
}

func (s *Store) DeleteNode(nodeID string) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	next := make([]ProxyNode, 0, len(s.cfg.Nodes))
	for _, n := range s.cfg.Nodes {
		if n.ID != nodeID {
			next = append(next, n)
		}
	}
	s.cfg.Nodes = next
	if s.cfg.SelectedNodeID == nodeID {
		if len(next) > 0 {
			s.cfg.SelectedNodeID = next[0].ID
		} else {
			s.cfg.SelectedNodeID = ""
		}
	}
	return s.saveLocked()
}

func (s *Store) SetProxyMode(mode ProxyMode) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.cfg.ProxyMode == mode {
		return nil
	}
	s.cfg.ProxyMode = mode
	return s.saveLocked()
}

func (s *Store) SetRunMode(mode RunMode) error {
	s.mu.Lock()
	defer s.mu.Unlock()
	if s.cfg.RunMode == mode {
		return nil
	}
	s.cfg.RunMode = mode
	return s.saveLocked()
}

func newID() string {
	var b [8]byte
	_, _ = rand.Read(b[:])
	return hex.EncodeToString(b[:])
}
