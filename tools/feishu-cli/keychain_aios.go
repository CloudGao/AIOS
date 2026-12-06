//go:build aios_keystore

// Android credential backend for the pinned official lark-cli distribution.
package keychain

import (
	"bufio"
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/hex"
	"encoding/json"
	"errors"
	"io"
	"net"
	"os"
	"path/filepath"
	"regexp"
	"time"
)

func bridgeError() error {
	var message struct {
		Unavailable string `json:"unavailable"`
	}
	data, err := os.ReadFile(filepath.Join(os.Getenv("AIOS_CLI_ROOT"), "credential-errors.json"))
	if err == nil && json.Unmarshal(data, &message) == nil && message.Unavailable != "" {
		return errors.New(message.Unavailable)
	}
	return errors.New("AIOS_CREDENTIAL_STORE_UNAVAILABLE")
}

// StorageDir contains upstream lock/DPoP metadata only; credentials use the bridge.
func StorageDir(service string) string {
	return filepath.Join(os.Getenv("HOME"), ".local", "share", service)
}

func bridgeCall(op, service, account, password string) (json.RawMessage, error) {
	endpoint, token := os.Getenv("AIOS_CREDENTIAL_SOCKET"), os.Getenv("AIOS_CREDENTIAL_TOKEN")
	if !regexp.MustCompile(`^aios_cli_credentials_[0-9]+_[a-f0-9-]+$`).MatchString(endpoint) || token == "" {
		return nil, bridgeError()
	}
	home, err := filepath.EvalSymlinks(os.Getenv("HOME"))
	if err != nil {
		return nil, bridgeError()
	}
	conn, err := net.DialTimeout("unix", "\x00"+endpoint, 10*time.Second)
	if err != nil {
		return nil, bridgeError()
	}
	defer conn.Close()
	_ = conn.SetDeadline(time.Now().Add(10 * time.Second))
	nonce := make([]byte, 32)
	if _, err = rand.Read(nonce); err != nil {
		return nil, bridgeError()
	}
	challenge := hex.EncodeToString(nonce)
	enc := json.NewEncoder(conn)
	if enc.Encode(map[string]string{"challenge": challenge}) != nil {
		return nil, bridgeError()
	}
	reader := bufio.NewReader(io.LimitReader(conn, 2*1024*1024))
	line, err := reader.ReadBytes('\n')
	if err != nil || len(line) > 4096 {
		return nil, bridgeError()
	}
	var hello struct {
		Proof string `json:"proof"`
	}
	if json.Unmarshal(line, &hello) != nil {
		return nil, bridgeError()
	}
	proof, err := base64.StdEncoding.DecodeString(hello.Proof)
	mac := hmac.New(sha256.New, []byte(token))
	mac.Write([]byte(challenge))
	if err != nil || !hmac.Equal(proof, mac.Sum(nil)) {
		return nil, bridgeError()
	}
	// No credential bytes leave this process before the server proves its identity.
	if enc.Encode(map[string]string{"op": op, "home": home, "service": service, "account": account, "password": password}) != nil {
		return nil, bridgeError()
	}
	line, err = reader.ReadBytes('\n')
	if err != nil {
		return nil, bridgeError()
	}
	var result struct {
		OK     bool            `json:"ok"`
		Result json.RawMessage `json:"result"`
	}
	if json.Unmarshal(line, &result) != nil || !result.OK {
		return nil, bridgeError()
	}
	return result.Result, nil
}
func platformGet(service, account string) (string, error) {
	raw, err := bridgeCall("getPassword", service, account, "")
	if err != nil {
		return "", err
	}
	if string(raw) == "null" {
		return "", nil
	}
	var value string
	if json.Unmarshal(raw, &value) != nil {
		return "", bridgeError()
	}
	return value, nil
}
func platformSet(service, account, data string) error {
	_, err := bridgeCall("setPassword", service, account, data)
	return err
}
func platformRemove(service, account string) error {
	_, err := bridgeCall("deletePassword", service, account, "")
	return err
}
