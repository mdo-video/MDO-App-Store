"""Render actual APK resources on an Android emulator. Never install target APKs."""
import base64, hashlib, io, subprocess, time
from PIL import Image
PKG='it.mdovideo.iconrenderer'

def adb(*args, **kw):
    return subprocess.check_output(['adb',*args],timeout=kw.pop('timeout',60),**kw)

def valid_icon(value):
    try:
        if not value or len(value)>54000:return False
        with Image.open(io.BytesIO(base64.b64decode(value,validate=True))) as im:
            if im.format!='PNG' or im.size!=(96,96):return False
            im.load()
            return im.convert('RGBA').getchannel('A').getbbox() is not None
    except Exception:return False

def render_native(apk):
    adb('shell','am','force-stop',PKG)
    adb('shell','run-as',PKG,'mkdir','-p','files')
    adb('shell','run-as',PKG,'rm','-f','files/result.txt','files/result.tmp','files/icon.png','files/input.apk')
    # Use adb's file-transfer protocol rather than relying on exec-in stdin.
    # The shell reads its staging file; run-as writes to the helper's private directory.
    remote_path='/data/local/tmp/mdo-icon-input.apk'
    errors=[]
    with open(apk,'rb') as src:
        expected=hashlib.file_digest(src,'sha256').hexdigest()
    def verify_transfer():
        size=adb('shell','run-as',PKG,'stat','-c','%s','files/input.apk').decode().strip()
        digest=adb('shell','run-as',PKG,'sha256sum','files/input.apk').decode().split()[0]
        if int(size)!=apk.stat().st_size or digest!=expected:
            raise RuntimeError('APK transfer integrity check failed')
    try:
        try:
            adb('push',str(apk),remote_path,timeout=240)
            adb('shell','-T',f'cat {remote_path} | run-as {PKG} tee files/input.apk >/dev/null',timeout=240)
            verify_transfer()
        except Exception as exc:
            errors.append(str(exc))
            adb('shell','run-as',PKG,'rm','-f','files/input.apk')
            try:
                with open(apk,'rb') as src:
                    subprocess.run(['adb','shell','-T',f'run-as {PKG} tee files/input.apk >/dev/null'],stdin=src,capture_output=True,check=True,timeout=240)
                verify_transfer()
            except Exception as fallback:
                raise RuntimeError('Both APK transfer methods failed: '+repr(errors+[str(fallback)])) from fallback
        print(f'APK transfer verified: {apk.stat().st_size} bytes, SHA-256 OK',flush=True)
    finally:
        adb('shell','rm','-f',remote_path)
    launch=adb('shell','am','start','-W','-n',PKG+'/.IconActivity').decode('utf-8','replace')
    if 'Error:' in launch:raise RuntimeError(launch)
    try:
        for i in range(100):
            result=subprocess.run(['adb','exec-out','run-as',PKG,'cat','files/result.txt'],capture_output=True,timeout=10)
            status=result.stdout.decode('utf-8','replace').strip()
            # adb exec-out can report exit 0 even for remote cat failures.
            # Only the helper's explicit sentinel is authoritative.
            if status.startswith('ERROR:'):raise RuntimeError(status)
            if status=='OK':
                data=adb('exec-out','run-as',PKG,'cat','files/icon.png')
                with Image.open(io.BytesIO(data)) as im:
                    out=io.BytesIO()
                    im.convert('RGBA').save(out,format='PNG',optimize=True)
                icon=base64.b64encode(out.getvalue()).decode('ascii')
                if not valid_icon(icon):raise RuntimeError('Invalid native launcher PNG')
                return icon
            time.sleep(0.5)
        logs=adb('logcat','-d','-t','150').decode('utf-8','replace')
        raise RuntimeError('Native icon renderer timed out: '+logs[-2000:])
    finally:
        adb('shell','am','force-stop',PKG)
        adb('shell','run-as',PKG,'rm','-f','files/input.apk','files/icon.png','files/result.txt')
