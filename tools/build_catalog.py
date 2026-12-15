"""Build catalog from stable public GitHub releases with verified APK metadata."""
import hashlib,json,os,re,subprocess,tempfile,pathlib,urllib.request,datetime,sys
ROOT=pathlib.Path(__file__).resolve().parent
OUT=pathlib.Path(sys.argv[1] if len(sys.argv)>1 else 'catalog.json')
PREV=pathlib.Path(sys.argv[2]) if len(sys.argv)>2 else OUT
old=json.loads(PREV.read_text()).get('apps',[]) if PREV.exists() else []
cache={(x['repo'],x['url'],x['sha256']):x for x in old}
apps=[]
AAPT=os.environ['AAPT']; SIGN=os.environ['APKSIGNER']
for spec in json.loads((ROOT/'apps.json').read_text()):
    repo=spec['repo']; fresh=[]
    try:
        release=json.loads(subprocess.check_output(['gh','api',f'repos/mdo-video/{repo}/releases/latest'],text=True,stderr=subprocess.DEVNULL))
        assert not release['draft'] and not release['prerelease']
        for asset in release['assets']:
            name=asset['name']; label=spec.get('assets',{}).get(name)
            if not label and spec.get('pattern') and re.fullmatch(spec['pattern'],name):label=spec['name']
            if not label:continue
            digest=asset.get('digest') or ''; sha=digest.removeprefix('sha256:'); url=asset['browser_download_url']; size=asset['size']
            assert re.fullmatch('[a-f0-9]{64}',sha) and 0<size<=500_000_000 and url.startswith(f'https://github.com/mdo-video/{repo}/releases/download/') and url.endswith('.apk')
            if (repo,url,sha) in cache:
                fresh.append(cache[(repo,url,sha)]);continue
            with tempfile.TemporaryDirectory() as td:
                file=pathlib.Path(td)/'app.apk'; h=hashlib.sha256();n=0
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
                prior=next((x for x in old if x['repo']==repo and x['package']==pkg),None)
                if prior and (code<prior['code'] or signers[0].lower()!=prior['signer'] or (code==prior['code'] and sha!=prior['sha256'])):
                    print(f'::warning::{repo}: downgrade, firma modificata o build diversa con stesso versionCode; conservato catalogo precedente');fresh.append(prior);continue
                fresh.append(dict(name=label,repo=repo,package=pkg,code=code,version=version,target=int(target.group(1)),min=int(minimum.group(1)),bytes=size,sha256=sha,signer=signers[0].lower(),url=url,notes=(release.get('body') or '')[:3000]))
        if not fresh:raise RuntimeError('nessun APK compatibile')
        apps.extend(fresh)
    except Exception as e:
        print(f'::warning::{repo}: {str(e)[:200]}')
        apps.extend(x for x in old if x['repo']==repo)
unique={}
for a in apps:
    if a['package'] in unique and a!=unique[a['package']]:
        print('::warning::package duplicato, variante esclusa: '+a['package']);continue
    unique[a['package']]=a
assert unique, 'Catalogo vuoto: non pubblicare'
assert any(a['repo']=='MDO-App-Store' for a in unique.values()),'Store non presente: non pubblicare'
OUT.write_text(json.dumps({'schema':1,'generated':datetime.datetime.now(datetime.timezone.utc).isoformat(),'apps':list(unique.values())},ensure_ascii=False,indent=2)+'\n')
print(f'Catalogo: {len(unique)} applicazioni verificate')
