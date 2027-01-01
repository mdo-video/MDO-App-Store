import test from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {createHash} from "node:crypto";
import {loadPolicy} from "../src/checkout-disclosures.mjs";
import {readFileSync} from "node:fs";
import worker,{products,validCapture,validCurrentCapture} from "../src/worker.mjs";
const sku="it.mdo.booth.camera", orderId="ORDER-1", captureId="CAPTURE-1", merchant="MERCHANT1";
const policy={schema:1,apps:{"Booth/Booth Camera":{mode:"paid",visible:true,priceCents:1500}}};
const catalog={schema:1,apps:[{repo:"Booth",name:"Booth Camera",package:sku,commercialMode:"paid",priceCents:1500,code:70,version:"70",bytes:3,sha256:"a".repeat(64),url:"https://github.com/mdo-video/Booth/releases/download/mdo-license-required/unavailable.apk"}]};
const origin="https://commerce.example.test", ua="__Host-mdo-license=";
const digest=createHash("sha256").update(JSON.stringify(loadPolicy({},"sandbox"))).digest("hex");
const assent=(quote)=>({quote:String(quote),policy:digest,accept:"1",immediate:"1"});
test("catalog requires agreement with current paid policy and correct price",()=>{
  assert.equal(products(policy,catalog)[0].cents,1500);
  assert.equal(products(policy,{...catalog,apps:[{...catalog.apps[0],priceCents:1}]}).length,0);
  assert.equal(products({schema:1,apps:{}},catalog).length,0);
});
test("capture matches reference, merchant, currency, amount and unambiguous completed status",()=>{
  const purchase={id:"ref",paypal_order:orderId,cents:1500,capture_id:captureId};
  const capture={id:captureId,status:"COMPLETED",amount:{currency_code:"EUR",value:"15.00"}};
  const order={id:orderId,status:"COMPLETED",purchase_units:[{reference_id:"ref",payee:{merchant_id:merchant},payments:{captures:[capture]}}]};
  assert.equal(validCapture(order,purchase,merchant),captureId);
  assert.equal(validCapture(order,purchase,"wrong"),null);
  assert.equal(validCapture(order,{...purchase,cents:1},merchant),null);
  assert.equal(validCapture({...order,status:"APPROVED"},purchase,merchant),null);
  assert.equal(validCurrentCapture({...capture,status:"REFUNDED"},purchase),false);
  assert.equal(validCurrentCapture(capture,purchase),true);
});
test("live mode fails closed even when secrets and bindings are configured",async()=>{
  const old=globalThis.fetch;
  let calls=0;
  globalThis.fetch=async()=>{calls++;throw Error("Live payment disabled");};
  const mustNotAccess=new Proxy({},{get(){calls++;throw Error("Resource should not be accessed");}});
  const env={DB:mustNotAccess,APKS:mustNotAccess,PAYPAL_ENV:"live",PUBLIC_ORIGIN:origin,PAYPAL_MERCHANT_ID:merchant,PAYPAL_CLIENT_ID:"id",PAYPAL_CLIENT_SECRET:"secret"};
  try {
    for(const enabled of [undefined,"false",false,true,"TRUE","1"]){
      for(const [path,method] of [["/","GET"],["/checkout","POST"],["/capture","POST"],["/download?sku="+sku,"GET"]]){
        const response=await worker.fetch(new Request(origin+path,{method,headers:method==="POST"?{Origin:origin,"Content-Type":"application/x-www-form-urlencoded"}:undefined,body:method==="POST"?"sku="+sku:undefined}),{...env,LIVE_PAYMENTS_ENABLED:enabled});
        assert.equal(response.status,503);assert.match(await response.text(),/Vendite non ancora attive/);
      }
    }
    for(const variables of [{LIVE_PAYMENTS_ENABLED:"true"},{LIVE_PAYMENTS_ENABLED:"true",CONTRACT_CONFIRMATION_READY:"true",CHECKOUT_POLICY_JSON:'{"schema":1,"ownerReviewed":false}'}]){
      const response=await worker.fetch(new Request(origin+"/"),{...env,...variables});
      assert.equal(response.status,503);assert.match(await response.text(),/Informazioni di vendita non ancora configurate/);
    }
    assert.equal(calls,0);
  } finally {globalThis.fetch=old;}
});
function database(){
  const db=new DatabaseSync(":memory:");db.exec(readFileSync(new URL("../schema.sql",import.meta.url),"utf8"));
  return {db,prepare(sql){const stmt=db.prepare(sql);return {bind(...args){return {first:async()=>stmt.get(...args),run:async()=>stmt.run(...args),all:async()=>({results:stmt.all(...args)})}}}}};
}
test("end-to-end sandbox: server price, session ownership, idempotent capture, recovery and refund",async()=>{
  const db=database();
  const env={DB:db,APKS:{head:async()=>{throw Error("sandbox must never access production APK")},get:async()=>{throw Error("sandbox must never access production APK")}},PAYPAL_ENV:"sandbox",PUBLIC_ORIGIN:origin,PAYPAL_MERCHANT_ID:merchant,PAYPAL_CLIENT_ID:"id",PAYPAL_CLIENT_SECRET:"secret"};
  let reference,captured=false,refunded=false,createCount=0,captureCount=0;
  const old=globalThis.fetch;
  globalThis.fetch=async (url,options={})=>{
    if(url.includes("raw.githubusercontent"))return Response.json(policy);
    if(url.includes("github.com"))return Response.json(catalog);
    if(url.endsWith("/v1/oauth2/token"))return Response.json({access_token:"test-access"});
    if(url.endsWith("/v2/checkout/orders")&&options.method==="POST"){
      createCount++;const body=JSON.parse(options.body);reference=body.purchase_units[0].reference_id;
      assert.deepEqual(body.purchase_units[0].amount,{currency_code:"EUR",value:"15.00"});
      return Response.json({id:orderId,links:[{rel:"approve",href:"https://www.sandbox.paypal.com/checkoutnow?token="+orderId}]});
    }
    const cap={id:captureId,status:refunded?"REFUNDED":"COMPLETED",amount:{currency_code:"EUR",value:"15.00"}};
    if(url.endsWith("/capture")){captureCount++;captured=true;return Response.json({status:"COMPLETED"});}
    if(url.endsWith("/"+orderId))return Response.json({id:orderId,status:captured?"COMPLETED":"APPROVED",purchase_units:[{reference_id:reference,payee:{merchant_id:merchant},payments:{captures:captured?[cap]:[]}}]});
    if(url.endsWith("/"+captureId))return Response.json(cap);
    throw Error("Unexpected request");
  };
  const request=(path,method="GET",cookie="",data={},originHeader=origin)=>worker.fetch(new Request(origin+path,{method,headers:{...(cookie?{Cookie:cookie}:{}),...(method==="POST"?{"Content-Type":"application/x-www-form-urlencoded",Origin:originHeader}:{})},...(method==="POST"?{body:new URLSearchParams(data)}:{})}),env);
  try{
    let res=await request("/");assert.equal(res.status,200);
    assert.equal(res.headers.get("referrer-policy"),"same-origin");
    assert.match(res.headers.get("content-security-policy"),/form-action 'self' https:\/\/www\.sandbox\.paypal\.com https:\/\/www\.paypal\.com;/);
    const cookie=res.headers.get("set-cookie").split(";")[0];assert.ok(cookie.startsWith(ua));
    assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
    assert.equal((await request("/checkout","POST",cookie,{sku},"https://attacker.example")).status,403);
    assert.equal((await request("/checkout","POST",cookie,{sku},"null")).status,403);
    assert.equal(createCount,0);
    for(const fields of [{},{...assent(1500),immediate:"0"},{...assent(1)},{...assent(1500),policy:"wrong"}]){
      const rejected=await request("/checkout","POST",cookie,{sku,...fields});
      assert.ok([400,409].includes(rejected.status));
    }
    assert.equal(createCount,0);
    res=await request("/checkout","POST",cookie,{sku,cents:"1",...assent(1500)});assert.equal(res.status,303);assert.match(res.headers.get("location"),/sandbox.paypal.com/);
    assert.equal((await request("/checkout","POST",cookie,{sku,...assent(1500)})).status,303);assert.equal(createCount,1);
    assert.equal((await request("/return?token="+orderId)).status,403);
    assert.equal((await request("/return?token="+orderId,"GET",cookie)).status,200);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);assert.equal(captureCount,1);
    res=await request("/?sku="+sku,"GET",cookie);
    const purchaseId=db.db.prepare("SELECT id FROM purchases WHERE sku=?").get(sku).id;
    const receipt="/purchase-contract?id="+purchaseId;
    assert.ok((await res.text()).includes(receipt));
    assert.equal((await request(receipt)).status,403);
    assert.equal((await request(receipt,"GET",ua+"0".repeat(64))).status,404);
    res=await request(receipt,"GET",cookie);
    assert.equal(res.status,200);assert.match(res.headers.get("content-disposition"),/attachment/);
    const receiptBody=await res.text();
    assert.match(receiptBody,/15\.00 EUR/);assert.match(receiptBody,/sandbox-1/);
    assert.match(receiptBody,/Consenso registrato/);assert.match(receiptBody,/SIMULAZIONE/);
    assert.ok(!receiptBody.includes(cookie.slice(ua.length)));
    res=await request("/download?sku="+sku,"GET",cookie);assert.equal(res.status,200);assert.match(await res.text(),/Nessun APK reale/);
    res=await request("/recover","POST","",{key:cookie.slice(ua.length)});assert.equal(res.status,303);assert.match(res.headers.get("set-cookie"),new RegExp(cookie));
    refunded=true;assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
  }finally{globalThis.fetch=old;}
});

const suite="it.mdo.booth.suite", skus=["it.mdo.booth.camera","it.mdo.booth.control","it.mdo.booth.tablet"];
const boothNames=["Booth Camera","Booth Control","Booth Tablet"];
const boothPrices=[1499,999,2499];
const suitePricing={schema:1,currency:"EUR",bundles:{[suite]:{name:"Booth Suite",priceCents:4499,visible:true,members:skus}}};
const suiteCatalog={schema:1,apps:skus.map((pkg,i)=>({...catalog.apps[0],name:boothNames[i],package:pkg,priceCents:boothPrices[i]}))};
const suitePolicy={schema:1,apps:Object.fromEntries(boothNames.map((name,i)=>["Booth/"+name,{mode:"paid",visible:true,priceCents:boothPrices[i]}]))};

test("suite is offered only with all three exact paid app identities, at a discount",()=>{
  const bundle=products(suitePolicy,suiteCatalog,suitePricing)[0];
  assert.equal(bundle.sku,suite);
  assert.equal(bundle.cents,4499);
  assert.deepEqual(bundle.members.map(a=>a.sku),skus);
  const hidden=structuredClone(suitePolicy);hidden.apps["Booth/Booth Tablet"].visible=false;
  assert.equal(products(hidden,suiteCatalog,suitePricing).some(a=>a.sku===suite),false);
  assert.equal(products(suitePolicy,{schema:1,apps:suiteCatalog.apps.slice(0,2)},suitePricing).some(a=>a.sku===suite),false);
  const wrongMember=structuredClone(suiteCatalog);wrongMember.apps[2].package="it.mdo.other";
  assert.equal(products(suitePolicy,wrongMember,suitePricing).some(a=>a.sku===suite),false);
  const altered=structuredClone(suitePricing);altered.bundles[suite].members[2]="it.mdo.other";
  assert.equal(products(suitePolicy,suiteCatalog,altered).some(a=>a.sku===suite),false);
});

test("suite sandbox: one server-priced checkout, three separate entitlements, no unrelated download, no duplicate sale and refund denial",async()=>{
  const db=database();
  const env={DB:db,APKS:{head:async()=>{throw Error("sandbox R2 access")},get:async()=>{throw Error("sandbox R2 access")}},PAYPAL_ENV:"sandbox",PUBLIC_ORIGIN:origin,PAYPAL_MERCHANT_ID:merchant,PAYPAL_CLIENT_ID:"id",PAYPAL_CLIENT_SECRET:"secret"};
  let reference,captured=false,refunded=false,createCount=0,captureCount=0;
  let activePricing=structuredClone(suitePricing);
  const old=globalThis.fetch;
  globalThis.fetch=async (url,options={})=>{
    if(url.endsWith("commerce-pricing.json"))return Response.json(activePricing);
    if(url.endsWith("catalog_policy.json"))return Response.json(suitePolicy);
    if(url.includes("github.com"))return Response.json(suiteCatalog);
    if(url.endsWith("/v1/oauth2/token"))return Response.json({access_token:"test-access"});
    if(url.endsWith("/v2/checkout/orders")&&options.method==="POST"){
      createCount++;const body=JSON.parse(options.body);reference=body.purchase_units[0].reference_id;
      assert.deepEqual(body.purchase_units[0].amount,{currency_code:"EUR",value:"44.99"});
      assert.equal(body.purchase_units[0].description,"Booth Suite");
      return Response.json({id:orderId,links:[{rel:"approve",href:"https://www.sandbox.paypal.com/checkoutnow?token="+orderId}]});
    }
    const cap={id:captureId,status:refunded?"REFUNDED":"COMPLETED",amount:{currency_code:"EUR",value:"44.99"}};
    if(url.endsWith("/capture")){captureCount++;captured=true;return Response.json({status:"COMPLETED"});}
    if(url.endsWith("/"+orderId))return Response.json({id:orderId,status:captured?"COMPLETED":"APPROVED",purchase_units:[{reference_id:reference,payee:{merchant_id:merchant},payments:{captures:captured?[cap]:[]}}]});
    if(url.endsWith("/"+captureId))return Response.json(cap);
    throw Error("Unexpected request");
  };
  const request=(path,method="GET",cookie="",data={})=>worker.fetch(new Request(origin+path,{method,headers:{...(cookie?{Cookie:cookie}:{}),...(method==="POST"?{"Content-Type":"application/x-www-form-urlencoded",Origin:origin}:{})},...(method==="POST"?{body:new URLSearchParams(data)}:{})}),env);
  try{
    let res=await request("/?sku="+suite);
    assert.equal(res.status,200);assert.match(await res.text(),/44,99 €.*Booth Camera.*Booth Control.*Booth Tablet/);
    const cookie=res.headers.get("set-cookie").split(";")[0];
    for(const sku of skus)assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
    res=await request("/checkout","POST",cookie,{sku:suite,cents:"1",...assent(4499)});assert.equal(res.status,303);assert.match(res.headers.get("location"),/sandbox.paypal.com/);
    // A changed list price does not mutate an already initiated order.
    activePricing.bundles[suite].priceCents=4399;
    res=await request("/?sku="+suite,"GET",cookie);assert.match(await res.text(),/Ordine già avviato: 44,99 €/);
    assert.equal((await request("/checkout","POST",cookie,{sku:suite,...assent(4499)})).status,303);assert.equal(createCount,1);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);assert.equal(captureCount,1);
    res=await request("/?sku="+suite,"GET",cookie);
    const body=await res.text();
    for(const sku of skus){
      assert.ok(body.includes("/download?sku="+sku));
      assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,200);
      assert.equal((await request("/download?sku="+sku)).status,403);
      res=await request("/checkout","POST",cookie,{sku});assert.equal(res.headers.get("location"),"/?sku="+sku);
    }
    assert.equal(createCount,1);
    assert.equal((await request("/download?sku=it.mdo.other","GET",cookie)).status,403);
    assert.equal((await request("/download?sku="+suite,"GET",cookie)).status,404);
    // Removing the offer cannot remove entitlements from a past purchase.
    activePricing.bundles[suite].visible=false;
    for(const sku of skus)assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,200);
    refunded=true;
    for(const sku of skus)assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
  }finally{globalThis.fetch=old;}
});

