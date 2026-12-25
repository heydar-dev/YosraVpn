// YosraVpn AmneziaWG personal-config engine (JNI).
//
// Runs an amneziawg-go device directly on the Android VpnService TUN file
// descriptor. The config (including the private key) arrives as one JSON
// object from Kotlin and is never printed. Exported C functions:
//
//	awgStart(fd, configJson) -> 0 on success, negative on failure
//	awgStop()
//	awgHandshakeSec() -> last handshake unix seconds, 0 if none
//	awgStats(rx*, tx*) -> received/transmitted bytes
//
// SPDX-License-Identifier: Apache-2.0 (this file; amneziawg-go is MIT —
// see THIRD_PARTY_NOTICES.md)
package main

/*
#include <stdlib.h>
#include <stdint.h>
#include <jni.h>
static const char* GetStringUTFChars(JNIEnv* env, jstring s, jboolean* isCopy) {
	return (*env)->GetStringUTFChars(env, s, isCopy);
}
static void ReleaseStringUTFChars(JNIEnv* env, jstring s, const char* chars) {
	(*env)->ReleaseStringUTFChars(env, s, chars);
}
static jlongArray NewLongArray(JNIEnv* env, jsize len) {
	return (*env)->NewLongArray(env, len);
}
static void SetLongArrayRegion(JNIEnv* env, jlongArray array, jsize start, jsize len, const jlong* buf) {
	(*env)->SetLongArrayRegion(env, array, start, len, buf);
}
static jstring NewStringUTF(JNIEnv* env, const char* s) {
	return (*env)->NewStringUTF(env, s);
}
*/
import "C"

import (
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"fmt"
	"net"
	"strconv"
	"strings"
	"sync"
	"unsafe"

	"github.com/amnezia-vpn/amneziawg-go/conn"
	"github.com/amnezia-vpn/amneziawg-go/device"
	"github.com/amnezia-vpn/amneziawg-go/tun"
)

type config struct {
	PrivateKey    string            `json:"privateKey"`
	MTU           int               `json:"mtu"`
	PeerPublicKey string            `json:"peerPublicKey"`
	PresharedKey  string            `json:"presharedKey"`
	Endpoint      string            `json:"endpoint"`
	AllowedIPs    []string          `json:"allowedIps"`
	Keepalive     int               `json:"keepalive"`
	Amnezia       map[string]string `json:"amnezia"`
}

var (
	mu      sync.Mutex
	dev     *device.Device
	lastErr string
)

func jstringToString(env *C.JNIEnv, value C.jstring) string {
	if unsafe.Pointer(value) == nil {
		return ""
	}
	chars := C.GetStringUTFChars(env, value, nil)
	if chars == nil {
		return ""
	}
	defer C.ReleaseStringUTFChars(env, value, chars)
	return C.GoString(chars)
}

func keyHex(b64 string) (string, error) {
	raw, err := base64.StdEncoding.DecodeString(strings.TrimSpace(b64))
	if err != nil {
		return "", err
	}
	if len(raw) != 32 {
		return "", fmt.Errorf("key length %d", len(raw))
	}
	return hex.EncodeToString(raw), nil
}

//export Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStart
func Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStart(env *C.JNIEnv, clazz C.jclass, fd C.jint, configJSON C.jstring) C.jint {
	_ = env
	_ = clazz
	mu.Lock()
	defer mu.Unlock()
	if dev != nil {
		dev.Close()
		dev = nil
	}
	var cfg config
	if err := json.Unmarshal([]byte(jstringToString(env, configJSON)), &cfg); err != nil {
		return -1
	}
	priv, err := keyHex(cfg.PrivateKey)
	if err != nil {
		return -2
	}
	pub, err := keyHex(cfg.PeerPublicKey)
	if err != nil {
		return -3
	}
	mtu := cfg.MTU
	if mtu < 576 || mtu > 9000 {
		mtu = 1280
	}
	// Resolve the endpoint outside the tunnel (own uid bypasses the TUN).
	endpoint := cfg.Endpoint
	if udpAddr, err := net.ResolveUDPAddr("udp", endpoint); err == nil && udpAddr.IP != nil {
		endpoint = udpAddr.String()
	}
	// Android VpnService TUN: the monitored CreateTUNFromFile path calls
	// TUNGETIFF/netlink/setMTU ioctls an unprivileged app cannot do, so it
	// always failed here (stage -4 on device). The unmonitored variant is
	// the Android route wireguard-android uses: nonblocking fd, no ioctls;
	// the MTU is already set on the VpnService.Builder by Kotlin. The fd
	// passed in is a dup owned by this device; Kotlin keeps the original.
	_ = mtu
	tunDevice, _, err := tun.CreateUnmonitoredTUNFromFD(int(fd))
	if err != nil {
		lastErr = err.Error()
		return -4
	}
	device := device.NewDevice(tunDevice, conn.NewDefaultBind(),
		device.NewLogger(device.LogLevelError, "awg: "))
	var uapi strings.Builder
	fmt.Fprintf(&uapi, "private_key=%s\n", priv)
	for _, key := range []string{"jc", "jmin", "jmax", "s1", "s2", "h1", "h2", "h3", "h4",
		"i1", "i2", "i3", "i4", "i5", "j1", "j2", "j3", "itime"} {
		if value, ok := cfg.Amnezia[key]; ok && strings.TrimSpace(value) != "" {
			fmt.Fprintf(&uapi, "%s=%s\n", key, strings.TrimSpace(value))
		}
	}
	fmt.Fprintf(&uapi, "public_key=%s\n", pub)
	if strings.TrimSpace(cfg.PresharedKey) != "" {
		psk, err := keyHex(cfg.PresharedKey)
		if err != nil {
			device.Close()
			return -5
		}
		fmt.Fprintf(&uapi, "preshared_key=%s\n", psk)
	}
	fmt.Fprintf(&uapi, "endpoint=%s\n", endpoint)
	allowed := cfg.AllowedIPs
	if len(allowed) == 0 {
		allowed = []string{"0.0.0.0/0", "::/0"}
	}
	for _, ip := range allowed {
		fmt.Fprintf(&uapi, "allowed_ip=%s\n", strings.TrimSpace(ip))
	}
	if cfg.Keepalive > 0 {
		fmt.Fprintf(&uapi, "persistent_keepalive_interval=%d\n", cfg.Keepalive)
	}
	if err := device.IpcSet(uapi.String()); err != nil {
		lastErr = "ipc set rejected"
		device.Close()
		return -6
	}
	if err := device.Up(); err != nil {
		lastErr = err.Error()
		device.Close()
		return -7
	}
	lastErr = ""
	dev = device
	return 0
}

//export Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStop
func Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStop(env *C.JNIEnv, clazz C.jclass) {
	mu.Lock()
	defer mu.Unlock()
	if dev != nil {
		dev.Close()
		dev = nil
	}
}

func ipcState() string {
	mu.Lock()
	defer mu.Unlock()
	if dev == nil {
		return ""
	}
	state, err := dev.IpcGet()
	if err != nil {
		return ""
	}
	return state
}

//export Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeHandshakeSec
func Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeHandshakeSec(env *C.JNIEnv, clazz C.jclass) C.jlong {
	for _, line := range strings.Split(ipcState(), "\n") {
		if strings.HasPrefix(line, "last_handshake_time_sec=") {
			sec, _ := strconv.ParseInt(strings.TrimPrefix(line, "last_handshake_time_sec="), 10, 64)
			return C.jlong(sec)
		}
	}
	return 0
}

//export Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStats
func Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeStats(env *C.JNIEnv, clazz C.jclass) C.jlongArray {
	var rxBytes, txBytes int64
	for _, line := range strings.Split(ipcState(), "\n") {
		if strings.HasPrefix(line, "rx_bytes=") {
			rxBytes, _ = strconv.ParseInt(strings.TrimPrefix(line, "rx_bytes="), 10, 64)
		}
		if strings.HasPrefix(line, "tx_bytes=") {
			txBytes, _ = strconv.ParseInt(strings.TrimPrefix(line, "tx_bytes="), 10, 64)
		}
	}
	values := []C.jlong{C.jlong(rxBytes), C.jlong(txBytes)}
	array := C.NewLongArray(env, 2)
	if unsafe.Pointer(array) != nil {
		C.SetLongArrayRegion(env, array, 0, 2, &values[0])
	}
	return array
}

//export Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeLastError
func Java_com_yosra_vpn_engine_personal_AmneziaWgNative_nativeLastError(env *C.JNIEnv, clazz C.jclass) C.jstring {
	mu.Lock()
	defer mu.Unlock()
	cstr := C.CString(lastErr)
	defer C.free(unsafe.Pointer(cstr))
	return C.NewStringUTF(env, cstr)
}

func main() {}
