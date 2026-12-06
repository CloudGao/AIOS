from pathlib import Path
import subprocess,os,json,time,shutil,hashlib
root=Path(__file__).resolve().parents[2];src=Path(os.environ.get('LARK_CLI_ROOT',root.parent/'lark-cli'));out=root/'.local/feishu-cli';overlay=root/'tools/feishu-cli'
assert subprocess.check_output(['git','-C',str(src),'rev-parse','HEAD'],text=True).strip()=='71f8b946f483575999994023b31453eddf8110e8'
for name in ['keychain_aios.go','keychain_aios_test.go']:shutil.copy2(overlay/name,src/'internal/keychain'/name)
p=src/'internal/keychain/keychain_other.go';s=p.read_text();p.write_text(s.replace('//go:build linux\n','//go:build linux && !aios_keystore\n'))
env=dict(os.environ);env.update(TMPDIR=str(out/'tmp'))
(out/'tmp').mkdir(parents=True,exist_ok=True)
def run(cmd,**kw):subprocess.run(cmd,env=env,check=True,**kw)
run(['gofmt','-w',str(src/'internal/keychain/keychain_aios.go'),str(src/'internal/keychain/keychain_aios_test.go')])
for name in ['keychain_aios.go','keychain_aios_test.go']:shutil.copy2(src/'internal/keychain'/name,overlay/name)
with (out/'native-build.log').open('w') as log:
 run(['go','test','-v','keychain_aios.go','keychain_aios_test.go'],cwd=src/'internal/keychain',stdout=log,stderr=subprocess.STDOUT)
 env.update(GOOS='android',GOARCH='arm64',CGO_ENABLED='1',CC=str(Path(env['ANDROID_NDK_ROOT'])/'toolchains/llvm/prebuilt/linux-x86_64/bin/aarch64-linux-android28-clang'))
 run(['go','build','-tags','aios_keystore','-trimpath','-buildmode=pie','-ldflags','-s -w -X github.com/larksuite/cli/internal/build.Version=71f8b946-aios1','-o',str(out/'libaios_lark_cli.so'),'.'],cwd=src,stdout=log,stderr=subprocess.STDOUT)
print(json.dumps({'sha256':hashlib.sha256((out/'libaios_lark_cli.so').read_bytes()).hexdigest(),'bytes':(out/'libaios_lark_cli.so').stat().st_size}))
