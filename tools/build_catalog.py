"""Build catalog from verified public or explicitly private GitHub APK releases."""
import hashlib,json,os,re,subprocess,tempfile,pathlib,urllib.request,datetime,sys
import base64,io,zipfile,struct,html
from catalog_policy import load_policy, publishable, spec_labels, key, public_entry
from paid_release_sources import grouped_specs, github, assert_private, download_asset
from PIL import Image
import cairosvg
from importlib.machinery import SourceFileLoader
native=SourceFileLoader('native_icon',str(pathlib.Path(__file__).resolve().parent/'icon-renderer'/'render.py')).load_module()
render_native=native.render_native
valid_icon=native.valid_icon

def icon_png(data):
    with Image.open(io.BytesIO(data)) as im:
        if im.width>2048 or im.height>2048: return ''
        im=im.convert('RGBA')
        im.thumbnail((96,96),Image.Resampling.LANCZOS)
        canvas=Image.new('RGBA',(96,96))
        canvas.alpha_composite(im,((96-im.width)//2,(96-im.height)//2))
        out=io.BytesIO()
        canvas.save(out,format='PNG',optimize=True)
        if out.tell()>40000: return ''
        return base64.b64encode(out.getvalue()).decode('ascii')

def vector_png(apk,name):
    # AAPT decodes compiled Android vector XML. Only simple, self-contained
    # paths are rendered; unsupported resources fall back to another icon.
    dump=subprocess.check_output([AAPT,'dump','xmltree',str(apk),name],text=True,stderr=subprocess.DEVNULL)
    if not re.search(r'E: vector\b',dump) or re.search(r'E: (group|clip-path|gradient|aapt:attr)\b',dump):return ''
    attrs={};paths=[];root=None
    for line in dump.splitlines():
        element=re.search(r'E: (\S+)',line)
        if element:
            if element[1]=='vector':root={};attrs=root
            elif element[1]=='path':attrs={};paths.append(attrs)
            else:attrs={}
        match=re.search(r'A: android:(\w+)(?:\(0x[0-9a-f]+\))?=(.*)',line)
        if match:attrs[match[1]]=match[2].strip()
    if not root or not paths:return ''
    def num(raw,default):
        if not raw:return default
        match=re.search(r'\(type 0x04\)0x([0-9a-f]+)',raw)
        if match:return struct.unpack('>f',bytes.fromhex(match[1].zfill(8)))[0]
        return float(raw.split()[0].strip('"'))
    def color(raw):
        match=re.search(r'\(type 0x1[cd ef]\)0x([0-9a-f]+)',raw or '')
        if not match:
            match=re.search(r'\(type 0x1[c-f]\)0x([0-9a-f]+)',raw or '')
        if not match:raise ValueError('unsupported vector color')
        val=match[1].zfill(8)
        return '#'+val[-6:],int(val[:2],16)/255
    w=num(root.get('viewportWidth'),0);h=num(root.get('viewportHeight'),0)
    if not (0<w<=1000 and 0<h<=1000):return ''
    svg=[f'<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96" viewBox="0 0 {w} {h}">']
    for path in paths:
        d=re.match(r'"([^"]+)"',path.get('pathData',''))
        if not d:return ''
        if any(k in path for k in ('trimPathStart','trimPathEnd','trimPathOffset')):return ''
        fill,alpha=color(path['fillColor']) if 'fillColor' in path else ('none',1)
        a=alpha*num(path.get('fillAlpha'),1)
        stroke,sa=color(path['strokeColor']) if 'strokeColor' in path else ('none',1)
        sw=num(path.get('strokeWidth'),0)
        svg.append(f'<path d="{html.escape(d[1],quote=True)}" fill="{fill}" fill-opacity="{a}" stroke="{stroke}" stroke-opacity="{sa*num(path.get("strokeAlpha"),1)}" stroke-width="{sw}"/>')
    svg.append('</svg>')
    return icon_png(cairosvg.svg2png(bytestring=''.join(svg).encode(),output_width=96,output_height=96))

def extract_icon(apk,badge):
    declared=re.findall(r"^application-icon-(\d+):'([^']+)'",badge,re.M)
    declared=[name for _,name in sorted(declared,key=lambda x:int(x[0]),reverse=True)]
    general=re.search(r"^application:.*?icon='([^']+)'",badge,re.M)
    if general:declared.append(general[1])
    with zipfile.ZipFile(apk) as z:
        names=z.namelist()
        base={pathlib.PurePosixPath(n).stem for n in declared}
        # AAPT may omit an XML launcher from badging. Resolve the actual application
        # android:icon resource ID through the compiled resource table instead.
        if not base:
            try:
                manifest=subprocess.check_output([AAPT,'dump','xmltree',str(apk),'AndroidManifest.xml'],text=True,stderr=subprocess.DEVNULL)
                app=re.search(r'E: application\b(.*?)(?=\n\s*E: |\Z)',manifest,re.S)
                icon_id=re.search(r'A: android:icon(?:\(0x[0-9a-f]+\))?=@(0x[0-9a-f]+)',app.group(1) if app else '')
                if icon_id:
                    resources=subprocess.check_output([AAPT,'dump','resources',str(apk)],text=True,stderr=subprocess.DEVNULL)
                    resource=re.search(r'(?:spec )?resource '+re.escape(icon_id[1])+r'\s+[^\s:]+:(?:drawable|mipmap)/([^\s:]+)',resources)
                    if resource:base.add(resource[1])
            except Exception:pass
        if not base:return ''
        matching=[n for n in names if n.startswith('res/') and pathlib.PurePosixPath(n).stem in base and not re.search(r'-v(?:2[6-9]|3\d)(?:/|-)',n)]
        raster=lambda n:n.lower().endswith(('.png','.webp','.jpg','.jpeg'))
        candidates=list(dict.fromkeys(declared+matching))
        for name in sorted((n for n in candidates if raster(n) and n in names),key=lambda n:z.getinfo(n).file_size,reverse=True):
            try:
                if z.getinfo(name).file_size>2_000_000:continue
                data=icon_png(z.read(name))
                if data:return data
            except Exception:continue
        for name in candidates:
            if not name.endswith('.xml') or name not in names:continue
            try:
                data=vector_png(apk,name)
                if data:return data
            except Exception:continue
    return ''

def torch_source_icon():
    # TorchTest's legacy APK had no launcher icon. Render the exact new
    # declared resource from its own repository, pinned by Git blob SHA.
    import xml.etree.ElementTree as ET
    sha='df01ff87f46a3eff4e998f9d907a926c9f1cb496'
    obj=json.loads(subprocess.check_output(['gh','api','repos/mdo-video/TorchTest/git/blobs/'+sha],text=True))
    data=base64.b64decode(obj['content'])
    assert hashlib.sha1(b'blob '+str(len(data)).encode()+b'\0'+data).hexdigest()==sha
    root=ET.fromstring(data);ns='{http://schemas.android.com/apk/res/android}'
    assert root.tag=='vector'
    w=float(root.attrib[ns+'viewportWidth']);h=float(root.attrib[ns+'viewportHeight'])
    assert 0<w<=1000 and 0<h<=1000
    svg=[f'<svg xmlns="http://www.w3.org/2000/svg" width="96" height="96" viewBox="0 0 {w} {h}">']
    for path in root:
        assert path.tag=='path'
        color=path.attrib[ns+'fillColor'];assert re.fullmatch(r'#[0-9A-Fa-f]{6}',color)
        d=path.attrib[ns+'pathData'];assert re.fullmatch(r'[MmZzLlHhVvCcSsQqTtAa0-9., +\-]+',d)
        svg.append(f'<path fill="{color}" d="{html.escape(d,quote=True)}"/>')
    svg.append('</svg>')
    return icon_png(cairosvg.svg2png(bytestring=''.join(svg).encode(),output_width=96,output_height=96))

ROOT=pathlib.Path(__file__).resolve().parent
OUT=pathlib.Path(sys.argv[1] if len(sys.argv)>1 else 'catalog.json')
PREV=pathlib.Path(sys.argv[2]) if len(sys.argv)>2 else OUT
specs=json.loads((ROOT/'apps.json').read_text())
rules=load_policy(ROOT/'catalog_policy.json',specs)
allowed_repos={spec['repo'] for spec in specs}
old=[x for x in (json.loads(PREV.read_text()).get('apps',[]) if PREV.exists() else []) if x['repo'] in allowed_repos and publishable(rules,x['repo'],x['name'])]
# Retain the verified legacy APK if a debug rebuild changed its signing key.
# Only its display icon changes, sourced from TorchTest's declared asset.
for entry in old:
    if entry['repo']=='TorchTest' and not valid_icon(entry.get('icon','')):
        entry['icon']=torch_source_icon();entry['icon_method']='official-source'
def commercial_fields(repo,name):
    rule=rules.get(key(repo,name),{'visible':True,'mode':'free'})
    return {'commercialMode':rule['mode'],'priceCents':rule.get('priceCents')}
cache={(x['repo'],x['url'],x['sha256']):x for x in old}
apps=[]
AAPT=os.environ['AAPT']; SIGN=os.environ['APKSIGNER']
sources=[group for spec in specs for group in grouped_specs(spec,rules)]
for spec,source,private in sources:
    repo=spec['repo']; fresh=[]
    if not any(publishable(rules,repo,label) for label in spec_labels(spec)):
        continue
    try:
        if private: assert_private(source)
        if spec.get('tagPrefix'):
            releases=json.loads(github('api',f'repos/mdo-video/{source}/releases?per_page=100',private=private))
            release=max((r for r in releases if not r['draft'] and not r['prerelease'] and r['tag_name'].startswith(spec['tagPrefix']) and any(a['name'] in spec['assets'] for a in r['assets'])),key=lambda r:r['published_at'])
        else:
            release=json.loads(github('api',f'repos/mdo-video/{source}/releases/latest',private=private))
        assert not release['draft'] and not release['prerelease']
        # Actual release publication time, not the catalog rebuild date.
        published_at=release.get('published_at')
        published_ms=int(datetime.datetime.fromisoformat(published_at.replace('Z','+00:00')).timestamp()*1000) if published_at else 0
        for asset in release['assets']:
            name=asset['name']; label=spec.get('assets',{}).get(name)
            if not label and spec.get('pattern') and re.fullmatch(spec['pattern'],name):label=spec['name']
            if not label or not publishable(rules,repo,label):continue
            digest=asset.get('digest') or ''; sha=digest.removeprefix('sha256:'); url=asset['browser_download_url']; size=asset['size']
            assert re.fullmatch('[a-f0-9]{64}',sha) and 0<size<=500_000_000 and url.startswith(f'https://github.com/mdo-video/{source}/releases/download/') and url.endswith('.apk')
            if (repo,url,sha) in cache and valid_icon(cache[(repo,url,sha)].get('icon','')):
                cached=cache[(repo,url,sha)]
                fresh.append(dict(cached,publishedAt=published_ms,catalogAddedAt=cached.get('catalogAddedAt',0),**commercial_fields(repo,label)));continue
            with tempfile.TemporaryDirectory() as td:
                file=pathlib.Path(td)/'app.apk'; h=hashlib.sha256();n=0
                if private:
                    download_asset(source, release['tag_name'], name, td, private=True)
                    file=pathlib.Path(td)/name
                    with file.open('rb') as src:
                        while chunk:=src.read(1024*1024):
                            n+=len(chunk);assert n<=size;h.update(chunk)
                else:
                    with urllib.request.urlopen(urllib.request.Request(url,headers={'User-Agent':'MDO-App-Store'}),timeout=45) as src,file.open('wb') as dst:
                        while chunk:=src.read(1024*1024):
                            n+=len(chunk);assert n<=size;h.update(chunk);dst.write(chunk)
                assert n==size and h.hexdigest()==sha
                badge=subprocess.check_output([AAPT,'dump','badging',str(file)],text=True)
                m=re.search(r"package: name='([^']+)' versionCode='(\d+)' versionName='([^']*)'",badge); assert m
                target=re.search(r"targetSdkVersion:'(\d+)'",badge);minimum=re.search(r"sdkVersion:'(\d+)'",badge);assert target and minimum
                cert=subprocess.check_output([SIGN,'verify','--print-certs',str(file)],text=True)
                signers=re.findall(r'Signer #\d+ certificate SHA-256 digest: ([0-9a-fA-F]{64})',cert);assert len(signers)==1
                pkg,code,version=m.groups();code=int(code)
                if spec.get('package'):
                    assert pkg==spec['package'] and signers[0].lower()==spec['signer']
                prior=next((x for x in old if x['repo']==repo and x['package']==pkg),None)
                if prior and (code<prior['code'] or signers[0].lower()!=prior['signer'] or (code==prior['code'] and sha!=prior['sha256'])):
                    print(f'::warning::{repo}: downgrade, firma modificata o build diversa con stesso versionCode; conservato catalogo precedente');fresh.append(dict(prior,**commercial_fields(repo,label)));continue
                icon=''
                method='android-v1'
                # First extract the current APK icon without starting any app.
                try:
                    icon=extract_icon(file,badge)
                    method='apk-original'
                except Exception:pass
                if not valid_icon(icon):
                    try:
                        icon=render_native(file)
                        method='android-v1'
                    except Exception as exc:
                        print(f'::warning::{label}: renderer nativo: {str(exc)[:200]}')
                # A verified previous icon is allowed if the same signed app
                # is updated; it must never prevent distribution of an APK.
                if not valid_icon(icon) and repo=='TorchTest':
                    icon=torch_source_icon();method='official-source'
                if not valid_icon(icon) and prior and valid_icon(prior.get('icon','')):
                    icon=prior['icon'];method=prior.get('icon_method','apk-original')
                assert valid_icon(icon),f'{name}: Android non ha restituito una icona valida'
                print(f'{label}: icona Android originale verificata')
                # Copying an identical release into a private repo is not an app update.
                original_time=prior.get('publishedAt',published_ms) if private and prior and prior['sha256']==sha else published_ms
                notes=prior.get('notes','') if private and prior and prior['sha256']==sha else (release.get('body') or '')[:3000]
                fresh.append(dict(name=label,repo=repo,package=pkg,code=code,version=version,target=int(target.group(1)),min=int(minimum.group(1)),bytes=size,sha256=sha,signer=signers[0].lower(),url=url,notes=notes,icon=icon,icon_method=method,publishedAt=original_time,catalogAddedAt=prior.get('catalogAddedAt',0) if prior else int(datetime.datetime.now(datetime.timezone.utc).timestamp()*1000),**commercial_fields(repo,label)))
        if not fresh:raise RuntimeError('nessun APK compatibile')
        if private:
            expected={key(repo,label) for label in spec_labels(spec) if publishable(rules,repo,label)}
            assert expected.issubset({key(repo,a['name']) for a in fresh}), 'Private APK source incomplete'
        apps.extend(fresh)
    except Exception as e:
        print(f'::warning::{repo}: {str(e)[:200]}')
        if private:
            raise RuntimeError(f'{source}: private source not verified; publication blocked') from e
        labels={key(repo,label) for label in spec_labels(spec)}
        previous=[x for x in old if x['repo']==repo and key(repo,x['name']) in labels]
        # Never silently replace a previously published app with an empty icon.
        if previous and any(not valid_icon(x.get('icon','')) for x in previous):
            raise RuntimeError(f'{repo}: impossibile recuperare tutte le icone originali; pubblicazione bloccata') from e
        if not previous and fresh:
            raise RuntimeError(f'{repo}: estrazione incompleta; pubblicazione bloccata') from e
        apps.extend(dict(entry,**commercial_fields(repo,entry['name'])) for entry in previous)
unique={}
for a in apps:
    if a['package'] in unique and a!=unique[a['package']]:
        print('::warning::package duplicato, variante esclusa: '+a['package']);continue
    unique[a['package']]=a
assert unique, 'Catalogo vuoto: non pubblicare'
assert all(publishable(rules,a['repo'],a['name']) for a in unique.values()), 'App non pubblicabile nel catalogo'
missing=[a['name'] for a in unique.values() if not valid_icon(a.get('icon',''))]
assert not missing, 'Icone originali mancanti: '+', '.join(missing)
assert {x['package'] for x in old}.issubset(unique), 'Applicazioni precedenti mancanti: non pubblicare'
assert any(a['repo']=='MDO-App-Store' for a in unique.values()),'Store non presente: non pubblicare'
OUT.write_text(json.dumps({'schema':1,'generated':datetime.datetime.now(datetime.timezone.utc).isoformat(),'apps':[public_entry(a) for a in unique.values()]},ensure_ascii=False,indent=2)+'\n')
print(f'Catalogo: {len(unique)} applicazioni verificate')
