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
    adb('shell','run-as',PKG,'rm','-f','files/result.txt','files/icon.png','files/input.apk')
    # Stream to the helper's private directory, avoiding scoped-storage restrictions.
    with open(apk,'rb') as src:
        subprocess.run(['adb','exec-in','run-as',PKG,'sh','-c','"cat > files/input.apk"'],stdin=src,check=True,timeout=180)
    adb('shell','am','start','-n',PKG+'/.IconActivity')
    try:
        for i in range(60):
            result=subprocess.run(['adb','exec-out','run-as',PKG,'cat','files/result.txt'],capture_output=True,timeout=10)
            if result.returncode==0 and result.stdout:
                status=result.stdout.decode('utf-8','replace')
                if status!='OK':raise RuntimeError(status)
                data=adb('exec-out','run-as',PKG,'cat','files/icon.png')
                icon=base64.b64encode(data).decode('ascii')
                if not valid_icon(icon):raise RuntimeError('Invalid native launcher PNG')
                return icon
            time.sleep(0.5)
        raise RuntimeError('Native icon renderer timed out')
    finally:
        adb('shell','am','force-stop',PKG)
        adb('shell','run-as',PKG,'rm','-f','files/input.apk','files/icon.png','files/result.txt')
