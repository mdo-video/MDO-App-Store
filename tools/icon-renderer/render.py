"""Render actual APK resources on an Android emulator. Never install target APKs."""
import base64, io, subprocess, time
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
    # Shell v2 with no PTY transports raw stdin AND the remote exit status.
    # A single quoted remote command prevents redirection by the outer shell.
    command=f"run-as {PKG} sh -c 'cat > files/input.apk'"
    with open(apk,'rb') as src:
        result=subprocess.run(['adb','shell','-T',command],stdin=src,capture_output=True,check=True,timeout=240)
    remote=adb('shell','run-as',PKG,'stat','-c','%s','files/input.apk').decode().strip()
    if int(remote)!=apk.stat().st_size:raise RuntimeError(f'APK transfer incomplete: {remote} vs {apk.stat().st_size}')
    print(f'APK transfer verified: {remote} bytes',flush=True)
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
