//go:build !windows

package core

import "os/exec"

func hideCmdWindow(_ *exec.Cmd) {}
