package keychain

import (
	"bufio"
	"crypto/hmac"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net"
	"os"
	"strings"
	"testing"
	"time"
)

func fakeBridge(t *testing.T, valid bool, result any) <-chan map[string]string {
	t.Helper()
	name := fmt.Sprintf("aios_cli_credentials_%d_%x", os.Getpid(), time.Now().UnixNano())
	listener, err := net.Listen("unix", "\x00"+name)
	if err != nil {
		t.Fatal(err)
	}
	t.Cleanup(func() { listener.Close() })
	t.Setenv("AIOS_CREDENTIAL_SOCKET", name)
	t.Setenv("AIOS_CREDENTIAL_TOKEN", "synthetic-proof-key")
	t.Setenv("HOME", t.TempDir())
	observed := make(chan map[string]string, 1)
	go func() {
		c, e := listener.Accept()
		if e != nil {
			return
		}
		defer c.Close()
		c.SetDeadline(time.Now().Add(time.Second * 2))
		r := bufio.NewReader(c)
		line, _ := r.ReadBytes('\n')
		var challenge map[string]string
		json.Unmarshal(line, &challenge)
		mac := hmac.New(sha256.New, []byte("synthetic-proof-key"))
		mac.Write([]byte(challenge["challenge"]))
		proof := base64.StdEncoding.EncodeToString(mac.Sum(nil))
		if !valid {
			proof = "invalid"
		}
		json.NewEncoder(c).Encode(map[string]any{"proof": proof})
		line, _ = r.ReadBytes('\n')
		var req map[string]string
		json.Unmarshal(line, &req)
		observed <- req
		json.NewEncoder(c).Encode(map[string]any{"ok": true, "result": result})
	}()
	return observed
}
func TestProofBeforeSecret(t *testing.T) {
	q := fakeBridge(t, false, nil)
	if platformSet("lark-cli", "fixture", "synthetic-secret") == nil {
		t.Fatal("accepted invalid proof")
	}
	if req := <-q; len(req) != 0 {
		t.Fatal("sent credential before proof")
	}
}
func TestGet(t *testing.T) {
	q := fakeBridge(t, true, "synthetic-value")
	v, e := platformGet("lark-cli", "fixture")
	if e != nil || v != "synthetic-value" {
		t.Fatal("read failed", e)
	}
	if (<-q)["op"] != "getPassword" {
		t.Fatal("operation")
	}
}
func TestAbsent(t *testing.T) {
	fakeBridge(t, true, nil)
	v, e := platformGet("lark-cli", "absent")
	if e != nil || v != "" {
		t.Fatal("missing semantics")
	}
}
func TestWrite(t *testing.T) {
	q := fakeBridge(t, true, nil)
	if platformSet("lark-cli", "fixture", "synthetic-value") != nil {
		t.Fatal("write")
	}
	req := <-q
	if req["password"] != "synthetic-value" || req["op"] != "setPassword" {
		t.Fatal("payload")
	}
}
func TestRemove(t *testing.T) {
	q := fakeBridge(t, true, false)
	if platformRemove("lark-cli", "absent") != nil {
		t.Fatal("remove")
	}
	if (<-q)["op"] != "deletePassword" {
		t.Fatal("operation")
	}
}
func TestMissingBridge(t *testing.T) {
	t.Setenv("AIOS_CREDENTIAL_SOCKET", "")
	if e := platformSet("lark-cli", "fixture", "synthetic-secret"); e == nil || strings.Contains(e.Error(), "synthetic-secret") {
		t.Fatal("must fail closed")
	}
}
