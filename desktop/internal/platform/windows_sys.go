//go:build windows

package platform

import (
	"fmt"
	"os"
	"os/exec"
	"path/filepath"
	"sync"
	"syscall"
	"unsafe"

	"golang.org/x/sys/windows"
	"golang.org/x/sys/windows/registry"
)

const (
	internetSettingsKeyPath       = `Software\Microsoft\Windows\CurrentVersion\Internet Settings`
	internetOptionSettingsChanged = 39
	internetOptionRefresh         = 37
	// Deliberately exclude 10.* so 10.66.66.0/24 reaches sing-box (which routes 10.66.66.0/24 via tunnel and other 10.x direct)
	defaultProxyOverride = `localhost;127.*;192.168.*;172.16.*;169.254.*;<local>`
)

var (
	wininetDLL        = windows.NewLazySystemDLL("wininet.dll")
	procInternetSetOp = wininetDLL.NewProc("InternetSetOptionW")

	jobMu     sync.Mutex
	jobHandle windows.Handle
)

func EnableSystemProxy(host string, port int) error {
	k, _, err := registry.CreateKey(registry.CURRENT_USER, internetSettingsKeyPath, registry.SET_VALUE)
	if err != nil {
		return fmt.Errorf("打开系统代理注册表失败：%w", err)
	}
	defer k.Close()

	if err := k.SetDWordValue("ProxyEnable", 1); err != nil {
		return fmt.Errorf("写入 ProxyEnable 失败：%w", err)
	}
	if err := k.SetStringValue("ProxyServer", fmt.Sprintf("%s:%d", host, port)); err != nil {
		return fmt.Errorf("写入 ProxyServer 失败：%w", err)
	}
	if err := k.SetStringValue("ProxyOverride", defaultProxyOverride); err != nil {
		return fmt.Errorf("写入 ProxyOverride 失败：%w", err)
	}
	notifyProxyChanged()
	return nil
}

func DisableSystemProxy() error {
	k, err := registry.OpenKey(registry.CURRENT_USER, internetSettingsKeyPath, registry.SET_VALUE)
	if err != nil {
		return nil
	}
	defer k.Close()
	_ = k.SetDWordValue("ProxyEnable", 0)
	notifyProxyChanged()
	return nil
}

func notifyProxyChanged() {
	_, _, _ = procInternetSetOp.Call(0, internetOptionSettingsChanged, 0, 0)
	_, _, _ = procInternetSetOp.Call(0, internetOptionRefresh, 0, 0)
}

func IsAdmin() bool {
	return windows.GetCurrentProcessToken().IsElevated()
}

func RelaunchAsAdmin() error {
	exePath, err := os.Executable()
	if err != nil {
		return err
	}
	exeDir := filepath.Dir(exePath)
	verbPtr, _ := windows.UTF16PtrFromString("runas")
	exePtr, _ := windows.UTF16PtrFromString(exePath)
	dirPtr, _ := windows.UTF16PtrFromString(exeDir)
	return windows.ShellExecute(0, verbPtr, exePtr, nil, dirPtr, windows.SW_SHOWNORMAL)
}

func ConfigureHiddenProcess(cmd *exec.Cmd) {
	cmd.SysProcAttr = &syscall.SysProcAttr{
		HideWindow:    true,
		CreationFlags: 0x08000000, // CREATE_NO_WINDOW
	}
}

// AttachKillOnCloseJob binds child sing-box.exe to a Windows Job Object so it is guaranteed
// to terminate automatically if Z.exe exits or is killed from Task Manager.
func AttachKillOnCloseJob(pid int) {
	jobMu.Lock()
	defer jobMu.Unlock()

	if jobHandle == 0 {
		h, err := windows.CreateJobObject(nil, nil)
		if err != nil {
			return
		}
		info := windows.JOBOBJECT_EXTENDED_LIMIT_INFORMATION{
			BasicLimitInformation: windows.JOBOBJECT_BASIC_LIMIT_INFORMATION{
				LimitFlags: windows.JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE,
			},
		}
		_, err = windows.SetInformationJobObject(
			h,
			windows.JobObjectExtendedLimitInformation,
			uintptr(unsafe.Pointer(&info)),
			uint32(unsafe.Sizeof(info)),
		)
		if err != nil {
			_ = windows.CloseHandle(h)
			return
		}
		jobHandle = h
	}

	proc, err := windows.OpenProcess(windows.PROCESS_SET_QUOTA|windows.PROCESS_TERMINATE, false, uint32(pid))
	if err != nil {
		return
	}
	defer windows.CloseHandle(proc)
	_ = windows.AssignProcessToJobObject(jobHandle, proc)
}

func OpenURLInBrowser(targetURL string) error {
	verbPtr, _ := windows.UTF16PtrFromString("open")
	urlPtr, _ := windows.UTF16PtrFromString(targetURL)
	return windows.ShellExecute(0, verbPtr, urlPtr, nil, nil, windows.SW_SHOWNORMAL)
}
