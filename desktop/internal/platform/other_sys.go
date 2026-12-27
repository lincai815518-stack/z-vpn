//go:build !windows

package platform

import "os/exec"

func EnableSystemProxy(_ string, _ int) error { return nil }
func DisableSystemProxy() error               { return nil }
func IsAdmin() bool                           { return true }
func RelaunchAsAdmin() error                  { return nil }
func ConfigureHiddenProcess(_ *exec.Cmd)      {}
func AttachKillOnCloseJob(_ int)              {}
func OpenURLInBrowser(_ string) error         { return nil }
