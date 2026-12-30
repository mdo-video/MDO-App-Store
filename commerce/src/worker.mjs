const POLICY = "https://raw.githubusercontent.com/mdo-video/MDO-App-Store/main/tools/catalog_policy.json";
const PRICING = "https://raw.githubusercontent.com/mdo-video/MDO-App-Store/main/tools/commerce-pricing.json";
const SUITE_SKU = "it.mdo.booth.suite";
// Immutable entitlement mapping: never expand old licenses by editing the catalog.
const SUITE_MEMBERS = Object.freeze({"it.mdo.booth.camera":"Booth/Booth Camera","it.mdo.booth.control":"Booth/Booth Control","it.mdo.booth.tablet":"Booth/Booth Tablet"});
const CATALOG = "https://github.com/mdo-video/MDO-App-Store/releases/download/catalog-v1/catalog-v2.json";
const COOKIE = "__Host-mdo-license";
const skuPattern = /^[A-Za-z][A-Za-z0-9_]*(\.[A-Za-z0-9_]+)+$/;
const tokenPattern = /^[a-f0-9]{64}$/;
const paypalId = /^[A-Za-z0-9_-]{1,64}$/;
const secureHeaders = {
  "Cache-Control":"no-store", "X-Content-Type-Options":"nosniff",
  // Same-origin form POSTs must keep their Origin header; cross-site referrers stay suppressed.
  "Referrer-Policy":"same-origin", "X-Frame-Options":"DENY",
  "Content-Security-Policy":"default-src 'none'; style-src 'unsafe-inline'; form-action 'self' https://www.sandbox.paypal.com https://www.paypal.com; base-uri 'none'; frame-ancestors 'none'",
  "Permissions-Policy":"camera=(), microphone=(), geolocation=()"
};
class HttpError extends Error { constructor(status, message){ super(message); this.status=status; } }
const fail = (status,msg)=>{throw new HttpError(status,msg)};
const esc = s => String(s ?? "").replace(/[&<>"']/g,c=>({"&":"&amp;","<":"&lt;",">":"&gt;",'"':"&quot;","'":"&#39;"}[c]));
const centsText = cents => (cents/100).toFixed(2);
const euro = cents => centsText(cents).replace(".",",")+" €";
const random = () => Array.from(crypto.getRandomValues(new Uint8Array(32)),b=>b.toString(16).padStart(2,"0")).join("");
const hash = async token => Array.from(new Uint8Array(await crypto.subtle.digest("SHA-256",new TextEncoder().encode(token))),b=>b.toString(16).padStart(2,"0")).join("");
const cookie = token => COOKIE+"="+token+"; Path=/; Secure; HttpOnly; SameSite=Lax; Max-Age=31536000";
function config(env){
  // Production must never become purchasable just because its secrets and bindings exist.
  // This is a separate, explicit server-side launch gate; sandbox remains unchanged.
  if (env.PAYPAL_ENV === "live" && env.LIVE_PAYMENTS_ENABLED !== "true") fail(503,"Vendite non ancora attive.");
  if (!["live","sandbox"].includes(env.PAYPAL_ENV) || !env.PAYPAL_CLIENT_ID || !env.PAYPAL_CLIENT_SECRET ||
      !env.PAYPAL_MERCHANT_ID || env.PAYPAL_MERCHANT_ID.startsWith("REPLACE") || !env.PUBLIC_ORIGIN ||
      !env.PUBLIC_ORIGIN.startsWith("https://") || env.PUBLIC_ORIGIN.includes("REPLACE") || !env.DB || !env.APKS) fail(503,"Acquisti non ancora configurati.");
  const origin=new URL(env.PUBLIC_ORIGIN).origin;
  if(origin!==env.PUBLIC_ORIGIN) fail(503,"Configurazione non valida.");
  return {mode:env.PAYPAL_ENV,origin,base:env.PAYPAL_ENV==="live"?"https://api-m.paypal.com":"https://api-m.sandbox.paypal.com"};
}
const response = (body,status=200,headers={})=>new Response(body,{status,headers:{...secureHeaders,...headers}});
function html(body,mode,status=200,headers={}){
  return response('<!doctype html><html lang="it"><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>MDO Store · Acquisti</title><style>body{margin:0;background:#101b19;color:#edf5f2;font:16px/1.5 system-ui,sans-serif}main{max-width:570px;padding:24px;margin:auto}h1{font-size:30px}a{color:#a8ecdc}article{padding:18px;border:1px solid #344c46;border-radius:20px;margin:12px 0}button,.btn{border:0;border-radius:28px;background:#a8ecdc;color:#123b36;font:600 16px system-ui;padding:13px 20px;display:inline-block;text-decoration:none;cursor:pointer}input{box-sizing:border-box;width:100%;padding:12px;border-radius:12px;border:1px solid #556b64;background:#1e2c29;color:inherit}code{overflow-wrap:anywhere;display:block;padding:12px;background:#1e2c29;border-radius:12px;user-select:all}small{color:#c4d6ce}</style><main><h1>MDO Store</h1>'+ (mode==="sandbox"?'<p><strong>Ambiente di prova PayPal · nessun addebito reale e nessun APK di produzione.</strong></p>':'')+body+'</main>',status,{"Content-Type":"text/html; charset=utf-8",...headers});
}
const redirect = (url,headers={})=>response(null,303,{Location:url,...headers});
async function fetchJSON(url,options={}){
  const res=await fetch(url,{...options,signal:AbortSignal.timeout(15000)});
  if(!res.ok) fail(502,"Servizio temporaneamente non disponibile.");
  return res.json();
}
export function products(policy,catalog,pricing=null){
  if(policy.schema!==1 || catalog.schema!==1 || !Array.isArray(catalog.apps)) fail(502,"Catalogo non disponibile.");
  const seen=new Set(),rows=[];
  for(const a of catalog.apps){
    const rule=policy.apps?.[a.repo+"/"+a.name];
    if(rule?.mode!=="paid"||rule.visible!==true||a.commercialMode!=="paid"||!Number.isInteger(rule.priceCents)||rule.priceCents!==a.priceCents||rule.priceCents<1||rule.priceCents>1000000) continue;
    if(!skuPattern.test(a.package)||a.package===SUITE_SKU||seen.has(a.package)||!Number.isSafeInteger(a.code)||a.code<1||!Number.isSafeInteger(a.bytes)||a.bytes<1||a.bytes>500000000||!tokenPattern.test(a.sha256)) continue;
    seen.add(a.package);
    rows.push({sku:a.package,rule:a.repo+"/"+a.name,name:a.name,version:a.version,cents:rule.priceCents,bytes:a.bytes,key:a.package+"/"+a.code+"-"+a.sha256+".apk"});
  }
  const bundle=pricing?.bundles?.[SUITE_SKU], memberSkus=Object.keys(SUITE_MEMBERS);
  if(pricing?.schema===1&&pricing.currency==="EUR"&&bundle?.visible===true&&
     bundle.name==="Booth Suite"&&Number.isInteger(bundle.priceCents)&&bundle.priceCents>0&&
     Array.isArray(bundle.members)&&bundle.members.length===memberSkus.length&&memberSkus.every(s=>bundle.members.includes(s))){
    const members=memberSkus.map(s=>rows.find(a=>a.sku===s&&a.rule===SUITE_MEMBERS[s]));
    if(members.every(Boolean)&&bundle.priceCents<members.reduce((acc,p)=>acc+p.cents,0)){
      rows.unshift({sku:SUITE_SKU,name:"Booth Suite",cents:bundle.priceCents,members});
    }
  }
  return rows;
}
async function inventory(){
  const [policy,catalog,pricing]=await Promise.all([fetchJSON(POLICY,{cache:"no-store"}),fetchJSON(CATALOG,{cache:"no-store"}),fetchJSON(PRICING,{cache:"no-store"})]);
  return products(policy,catalog,pricing);
}
async function paypalToken(env,c){
  const json=await fetchJSON(c.base+"/v1/oauth2/token",{method:"POST",headers:{Authorization:"Basic "+btoa(env.PAYPAL_CLIENT_ID+":"+env.PAYPAL_CLIENT_SECRET),"Content-Type":"application/x-www-form-urlencoded"},body:"grant_type=client_credentials"});
  if(typeof json.access_token!=="string")fail(502,"PayPal non disponibile.");
  return json.access_token;
}
async function pp(env,c,path,method="GET",body=null,requestId=null){
  const t=await paypalToken(env,c);
  const headers={Authorization:"Bearer "+t,"Content-Type":"application/json"};
  if(requestId)headers["PayPal-Request-Id"]=requestId;
  return fetchJSON(c.base+path,{method,headers,...(body===null?{}:{body:JSON.stringify(body)})});
}
export function validCapture(order,purchase,merchant){
  const units=order?.purchase_units;
  if(order?.id!==purchase.paypal_order||order.status!=="COMPLETED"||!Array.isArray(units)||units.length!==1)return null;
  const unit=units[0],captures=unit.payments?.captures;
  if(unit.reference_id!==purchase.id||unit.payee?.merchant_id!==merchant||!Array.isArray(captures)||captures.length!==1)return null;
  const capture=captures[0];
  return capture.status==="COMPLETED"&&paypalId.test(capture.id)&&capture.amount?.currency_code==="EUR"&&capture.amount.value===centsText(purchase.cents)?capture.id:null;
}
export function validCurrentCapture(capture,purchase){
  return capture?.id===purchase.capture_id&&capture.status==="COMPLETED"&&capture.amount?.currency_code==="EUR"&&capture.amount.value===centsText(purchase.cents);
}
function approvalLink(order,mode){
  const link=order.links?.find(l=>["approve","payer-action"].includes(l.rel))?.href;
  if(!link||!paypalId.test(order.id))fail(502,"Risposta PayPal non valida.");
  const u=new URL(link),host=mode==="live"?"www.paypal.com":"www.sandbox.paypal.com";
  if(u.protocol!=="https:"||u.hostname!==host||u.username||u.password||u.port)fail(502,"Risposta PayPal non valida.");
  return link;
}
function sessionToken(request){
  const match=(request.headers.get("Cookie")||"").split(";").map(s=>s.trim()).find(s=>s.startsWith(COOKIE+"="));
  const value=match?.slice(COOKIE.length+1);
  return tokenPattern.test(value||"")?value:null;
}
function sameOrigin(request,c){
  if(request.headers.get("Origin")!==c.origin)fail(403,"Operazione non autorizzata.");
}
const getPurchase = (env,h,sku,mode)=>env.DB.prepare("SELECT * FROM purchases WHERE session_hash=? AND sku=? AND mode=?").bind(h,sku,mode).first();
// Bundle ownership is recorded once, not as three synthetic PayPal captures.
async function entitlementRows(env,h,sku,mode){
  const keys=Object.hasOwn(SUITE_MEMBERS,sku)?[sku,SUITE_SKU]:[sku];
  const rows=await Promise.all(keys.map(key=>getPurchase(env,h,key,mode)));
  return rows.filter(r=>r?.state==="completed"&&paypalId.test(r.capture_id||""));
}
async function available(env,c,p){
  if(c.mode==="sandbox")return true;
  const files=await Promise.all((p.members||[p]).map(async a=>{const file=await env.APKS.head(a.key);return file?.size===a.bytes;}));
  return files.every(Boolean);
}
const downloadLink=p=>'<p><a class="btn" href="/download?sku='+encodeURIComponent(p.sku)+'">Scarica / aggiorna '+esc(p.name)+'</a></p>';
const byOrder = (env,h,order,mode)=>env.DB.prepare("SELECT * FROM purchases WHERE session_hash=? AND paypal_order=? AND mode=?").bind(h,order,mode).first();
async function form(request){
  if(!request.headers.get("Content-Type")?.startsWith("application/x-www-form-urlencoded"))fail(415,"Formato non valido.");
  const body=await request.text();if(body.length>2048)fail(413,"Richiesta troppo grande.");
  return new URLSearchParams(body);
}
export default {async fetch(request,env){
  let mode=env.PAYPAL_ENV;
  try {
    const c=config(env),url=new URL(request.url);
    if(url.origin!==c.origin)fail(400,"Indirizzo non valido.");
    const path=url.pathname;
    if(request.method!=="GET"&&request.method!=="POST")fail(405,"Metodo non consentito.");
    if(request.method==="POST")sameOrigin(request,c);
    const existing=sessionToken(request),token=existing||random(),h=await hash(token);
    const sessionHeaders=existing?{}:{"Set-Cookie":cookie(token)};
    if(request.method==="POST"&&path==="/recover"){
      const f=await form(request),key=f.get("key")?.trim().toLowerCase();
      if(!tokenPattern.test(key||""))fail(400,"Codice di recupero non valido.");
      const row=await env.DB.prepare("SELECT id FROM purchases WHERE session_hash=? AND mode=? AND state='completed' LIMIT 1").bind(await hash(key),c.mode).first();
      if(!row)fail(404,"Nessun acquisto associato.");
      return redirect("/",{"Set-Cookie":cookie(key)});
    }
    if(request.method==="GET"&&path==="/"){
      const list=await inventory(),focus=url.searchParams.get("sku");
      const entries=[];
      for(const p of list.filter(x=>!focus||x.sku===focus)){
        const bought=await getPurchase(env,h,p.sku,c.mode);
        const members=p.members||[p];
        const owns=await Promise.all(members.map(async a=>(await entitlementRows(env,h,a.sku,c.mode)).length>0));
        const allOwned=owns.every(Boolean);
        const canBuy=await available(env,c,p);
        const details=p.members?' · '+p.members.map(a=>esc(a.name)).join(' + '):' · v'+esc(p.version);
        const pending=bought?.state==="pending"?'<p><small>Ordine già avviato: '+esc(euro(bought.cents))+'</small></p>':'';
        const partial=p.members&&!allOwned&&owns.some(Boolean)?'<p><small>Possiedi già una delle app incluse. Il pacchetto costa comunque '+esc(euro(p.cents))+'; non sono previsti crediti automatici.</small></p>':'';
        entries.push('<article><strong>'+esc(p.name)+'</strong><p>'+esc(euro(p.cents))+details+'</p>'+pending+partial+
          (allOwned?members.map(downloadLink).join(""):
           !canBuy?'<small>Download protetto in preparazione.</small>':
           '<form method="post" action="/checkout"><input type="hidden" name="sku" value="'+esc(p.sku)+'"><button>'+(bought?.state==="pending"?"Riprendi ordine":"Acquista con PayPal")+'</button></form>')+'</article>');
      }
      const owned=await env.DB.prepare("SELECT id FROM purchases WHERE session_hash=? AND mode=? AND state='completed' LIMIT 1").bind(h,c.mode).first();
      const recovery=owned?'<article><strong>Codice di recupero personale</strong><p>Salvalo in un luogo sicuro per reinstallare le app su un altro dispositivo. Non condividerlo.</p><code>'+esc(token)+'</code></article>':'';
      return html((entries.join("")||"<p>Nessuna app in vendita.</p>")+recovery+'<article><form method="post" action="/recover"><label>Hai già acquistato? Inserisci il codice di recupero<input name="key" autocomplete="off" maxlength="64" required></label><p><button>Ripristina acquisti</button></p></form></article>',c.mode,200,sessionHeaders);
    }
    if(request.method==="POST"&&path==="/checkout"){
      if(!existing)fail(400,"Riapri il catalogo con i cookie attivi.");
      const f=await form(request),sku=f.get("sku");
      const p=(await inventory()).find(x=>x.sku===sku);if(!p)fail(404,"App non acquistabile.");
      const owns=await Promise.all((p.members||[p]).map(async a=>(await entitlementRows(env,h,a.sku,c.mode)).length>0));
      if(owns.every(Boolean))return redirect("/?sku="+encodeURIComponent(sku));
      if(!await available(env,c,p))fail(503,"APK protetto non ancora disponibile.");
      await env.DB.prepare("INSERT OR IGNORE INTO purchases(id,session_hash,sku,mode,cents,created_at) VALUES(?,?,?,?,?,?)")
        .bind(crypto.randomUUID(),h,p.sku,c.mode,p.cents,Date.now()).run();
      const purchase=await getPurchase(env,h,p.sku,c.mode);
      if(purchase.state==="completed")return redirect("/?sku="+encodeURIComponent(sku));
      if(purchase.paypal_order&&purchase.approval_url)return redirect(purchase.approval_url);
      // Price, reference, currency and merchant are server-side, never supplied by the browser.
      const order=await pp(env,c,"/v2/checkout/orders","POST",{
        intent:"CAPTURE",purchase_units:[{reference_id:purchase.id,description:p.name,amount:{currency_code:"EUR",value:centsText(purchase.cents)}}],
        payment_source:{paypal:{experience_context:{shipping_preference:"NO_SHIPPING",user_action:"PAY_NOW",return_url:c.origin+"/return",cancel_url:c.origin+"/?sku="+encodeURIComponent(sku)}}}
      },purchase.id);
      const link=approvalLink(order,c.mode);
      await env.DB.prepare("UPDATE purchases SET paypal_order=?,approval_url=? WHERE id=? AND paypal_order IS NULL").bind(order.id,link,purchase.id).run();
      const saved=await getPurchase(env,h,p.sku,c.mode);
      return redirect(saved.approval_url);
    }
    if(path==="/return"&&request.method==="GET"){
      const order=url.searchParams.get("token");
      if(!existing||!paypalId.test(order||"")||!await byOrder(env,h,order,c.mode))fail(403,"Ordine non associato a questa sessione.");
      return html('<article><p>PayPal ha restituito il tuo ordine. Conferma per verificare il pagamento e attivare la licenza.</p><form method="post" action="/capture"><input type="hidden" name="order" value="'+esc(order)+'"><button>Completa acquisto</button></form></article>',c.mode);
    }
    if(path==="/capture"&&request.method==="POST"){
      const f=await form(request),id=f.get("order");
      if(!existing||!paypalId.test(id||""))fail(403,"Ordine non valido.");
      const purchase=await byOrder(env,h,id,c.mode);if(!purchase)fail(403,"Ordine non associato.");
      if(purchase.state==="completed")return redirect("/?sku="+encodeURIComponent(purchase.sku));
      // If the previous capture timed out or the client retried, read the order before a new capture.
      let order=await pp(env,c,"/v2/checkout/orders/"+id);
      if(order.status==="APPROVED"){
        try { await pp(env,c,"/v2/checkout/orders/"+id+"/capture","POST",{},purchase.id+"-capture"); }
        catch(e){ /* A retry may have captured successfully; verify from PayPal below. */ }
        order=await pp(env,c,"/v2/checkout/orders/"+id);
      }
      const capture=validCapture(order,purchase,env.PAYPAL_MERCHANT_ID);
      if(!capture)fail(409,"Pagamento non completato o non verificabile. Nessuna licenza attivata.");
      await env.DB.prepare("UPDATE purchases SET state='completed',capture_id=?,completed_at=? WHERE id=? AND state='pending'")
        .bind(capture,Date.now(),purchase.id).run();
      return redirect("/?sku="+encodeURIComponent(purchase.sku));
    }
    if(path==="/download"&&request.method==="GET"){
      const sku=url.searchParams.get("sku");
      if(!existing||!skuPattern.test(sku||""))fail(403,"Licenza richiesta.");
      if(sku===SUITE_SKU)fail(404,"Il pacchetto contiene tre download separati.");
      const purchases=await entitlementRows(env,h,sku,c.mode);
      if(!purchases.length)fail(403,"Licenza richiesta.");
      let authorized=false;
      for(const purchase of purchases){
        const capture=await pp(env,c,"/v2/payments/captures/"+purchase.capture_id);
        if(validCurrentCapture(capture,purchase)){authorized=true;break;}
      }
      if(!authorized)fail(403,"Pagamento rimborsato, in sospeso o non valido.");
      if(c.mode==="sandbox")return response("Licenza PayPal sandbox verificata. Nessun APK reale viene distribuito.",200,{"Content-Type":"text/plain; charset=utf-8"});
      const p=(await inventory()).find(x=>x.sku===sku&&!x.members);if(!p)fail(404,"App non disponibile.");
      const object=await env.APKS.get(p.key);
      if(!object||object.size!==p.bytes)fail(503,"APK protetto non ancora disponibile.");
      return response(object.body,200,{"Content-Type":"application/vnd.android.package-archive","Content-Disposition":'attachment; filename="'+sku+'.apk"',"Content-Length":String(object.size)});
    }
    fail(404,"Pagina non trovata.");
  }catch(e){return html('<p>'+esc(e instanceof HttpError?e.message:"Errore temporaneo. Riprova.")+'</p><p><a href="/">Torna al catalogo</a></p>',mode,e instanceof HttpError?e.status:500);}
}};
