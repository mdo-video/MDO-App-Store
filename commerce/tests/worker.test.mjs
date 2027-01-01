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


test("live workflow with mocked PayPal and email: no capture without address, queued receipt, cron retry, one email, authorized download",async()=>{
  const db=database();
  const testLegal={schema:1,ownerReviewed:true,...loadPolicy({},"sandbox"),version:"test-live-1"};
  const liveDigest=createHash("sha256").update(JSON.stringify(loadPolicy({CHECKOUT_POLICY_JSON:JSON.stringify(testLegal),CONTRACT_CONFIRMATION_READY:"true"},"live"))).digest("hex");
  const env={DB:db,APKS:{head:async()=>({size:3}),get:async()=>({size:3,body:"apk"})},PAYPAL_ENV:"live",PUBLIC_ORIGIN:origin,PAYPAL_MERCHANT_ID:merchant,PAYPAL_CLIENT_ID:"mock-id",PAYPAL_CLIENT_SECRET:"mock-secret",LIVE_PAYMENTS_ENABLED:"true",CONTRACT_CONFIRMATION_READY:"true",CHECKOUT_POLICY_JSON:JSON.stringify(testLegal),RECEIPT_EMAIL_ENABLED:"true",RESEND_API_KEY:"mock-api-key-not-real",RECEIPT_FROM:"store@example.invalid"};
  let reference,captured=false,refunded=false,recipient=null,correctMerchant=false,captureCount=0,sendCount=0,firstPayload,firstKey;
  const old=globalThis.fetch;
  globalThis.fetch=async (url,options={})=>{
    if(url.includes("raw.githubusercontent"))return Response.json(policy);
    if(url.includes("github.com"))return Response.json(catalog);
    if(url==="https://api.resend.com/emails"){
      sendCount++;
      assert.equal(captured,true);
      assert.equal(options.headers.Authorization,"Bearer "+env.RESEND_API_KEY);
      const body=JSON.parse(options.body);
      assert.deepEqual(body.to,["buyer@example.invalid"]);
      assert.equal(body.from,"MDO Store <store@example.invalid>");
      assert.match(body.text,/15\.00 EUR/);
      assert.match(body.text,/Consenso registrato/);
      assert.ok(!body.text.includes("mock-secret"));
      assert.ok(!body.text.includes("mock-api-key"));
      if(sendCount===1){firstPayload=options.body;firstKey=options.headers["Idempotency-Key"];return Response.json({}, {status:503});}
      assert.equal(options.body,firstPayload);assert.equal(options.headers["Idempotency-Key"],firstKey);
      return Response.json({id:"mock-message-id"});
    }
    assert.ok(url.startsWith("https://api-m.paypal.com/"));
    if(url.endsWith("/v1/oauth2/token"))return Response.json({access_token:"mock-token"});
    if(url.endsWith("/v2/checkout/orders")&&options.method==="POST"){
      reference=JSON.parse(options.body).purchase_units[0].reference_id;
      return Response.json({id:orderId,links:[{rel:"approve",href:"https://www.paypal.com/checkoutnow?token="+orderId}]});
    }
    const cap={id:captureId,status:refunded?"REFUNDED":"COMPLETED",amount:{currency_code:"EUR",value:"15.00"}};
    if(url.endsWith("/capture")){captureCount++;captured=true;return Response.json({status:"COMPLETED"});}
    if(url.endsWith("/"+orderId))return Response.json({
      id:orderId,status:captured?"COMPLETED":"APPROVED",
      ...(recipient?{payment_source:{paypal:{email_address:recipient}}}:{}),
      purchase_units:[{reference_id:reference,payee:{merchant_id:correctMerchant?merchant:"wrong"},amount:{currency_code:"EUR",value:"15.00"},payments:{captures:captured?[cap]:[]}}]
    });
    if(url.endsWith("/"+captureId))return Response.json(cap);
    throw Error("Unexpected request");
  };
  const request=(path,method="GET",cookie="",data={},override={})=>worker.fetch(new Request(origin+path,{method,headers:{...(cookie?{Cookie:cookie}:{}),...(method==="POST"?{"Content-Type":"application/x-www-form-urlencoded",Origin:origin}:{})},...(method==="POST"?{body:new URLSearchParams(data)}:{})}),{...env,...override});
  try{
    let res=await request("/","GET","",{},{RECEIPT_EMAIL_ENABLED:"false"});
    assert.equal(res.status,503);assert.match(await res.text(),/Conferma email non ancora configurata/);
    res=await request("/");assert.equal(res.status,200);
    const cookie=res.headers.get("set-cookie").split(";")[0];
    res=await request("/checkout","POST",cookie,{sku,...assent(1500),policy:liveDigest});
    assert.equal(res.status,303);
    correctMerchant=true;
    res=await request("/capture","POST",cookie,{order:orderId,email:"injected@example.invalid"});
    assert.equal(res.status,409);assert.match(await res.text(),/nessun nuovo addebito/);assert.equal(captureCount,0);
    recipient="buyer@example.invalid";correctMerchant=false;
    res=await request("/capture","POST",cookie,{order:orderId});assert.equal(res.status,409);assert.equal(captureCount,0);
    correctMerchant=true;
    res=await request("/capture","POST",cookie,{order:orderId,email:"injected@example.invalid"});assert.equal(res.status,303);
    assert.equal(captureCount,1);assert.equal(sendCount,1);
    let row=db.db.prepare("SELECT * FROM receipt_outbox").get();
    assert.equal(row.state,"queued");assert.equal(row.recipient,"buyer@example.invalid");
    assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,503);
    res=await request("/purchase-contract?id="+reference,"GET",cookie);assert.equal(res.status,200);
    const text=await res.text();assert.ok(!text.includes(cookie.slice(ua.length)));
    res=await request("/capture","POST",cookie,{order:orderId});assert.equal(res.status,303);
    assert.equal(captureCount,1);assert.equal(sendCount,1);
    db.db.prepare("UPDATE receipt_outbox SET next_attempt_at=0").run();
    const jobs=[];
    await worker.scheduled({},env,{waitUntil(p){jobs.push(p);}});await Promise.all(jobs);
    row=db.db.prepare("SELECT * FROM receipt_outbox").get();
    assert.equal(row.state,"accepted");assert.equal(row.provider_id,"mock-message-id");assert.equal(sendCount,2);
    const next=[];await worker.scheduled({},env,{waitUntil(p){next.push(p);}});await Promise.all(next);assert.equal(sendCount,2);
    res=await request("/download?sku="+sku,"GET",cookie);assert.equal(res.status,200);assert.equal(await res.text(),"apk");
    refunded=true;assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
  }finally{globalThis.fetch=old;}
});

test("receipt retry window, sandbox isolation and pending payment prevent outbound calls",async()=>{
  const {sendReceipt}=await import("../src/receipt-email.mjs");
  const db=database(),now=Date.now();
  const env={DB:db,PAYPAL_ENV:"live",RECEIPT_EMAIL_ENABLED:"true",RESEND_API_KEY:"mock-api-key-not-real",RECEIPT_FROM:"store@example.invalid"};
  const insert=db.db.prepare("INSERT INTO purchases(id,session_hash,sku,mode,cents,created_at,state,capture_id,completed_at) VALUES(?,?,?,?,?,?,?,?,?)");
  const outbox=db.db.prepare("INSERT INTO receipt_outbox(purchase_id,recipient,sender,state,created_at,next_attempt_at,first_attempt_at) VALUES(?,?,?,?,?,?,?)");
  insert.run("old","hash1",sku,"live",1500,now,"completed","cap-old",now);
  outbox.run("old","buyer@example.invalid","store@example.invalid","queued",now,0,now-23*3600000);
  insert.run("pending","hash2",sku,"live",1500,now,"pending",null,null);
  outbox.run("pending","buyer@example.invalid","store@example.invalid","awaiting_payment",now,0,null);
  let calls=0;const old=globalThis.fetch;globalThis.fetch=async()=>{calls++;throw Error("No outbound requests");};
  try{
    assert.equal(await sendReceipt(env,"old",now),"needs_review");
    assert.equal(await sendReceipt(env,"pending",now),"awaiting_payment");
    assert.equal(await sendReceipt({...env,PAYPAL_ENV:"sandbox"},"pending",now),"disabled");
    assert.equal(calls,0);
  }finally{globalThis.fetch=old;}
});

test("scheduled reconciliation reads an externally completed order but never initiates capture",async()=>{
  const {contractSnapshot}=await import("../src/checkout-disclosures.mjs");
  const db=database(),id="interrupted-payment",now=Date.now();
  const env={DB:db,PAYPAL_ENV:"live",PAYPAL_CLIENT_ID:"mock-id",PAYPAL_CLIENT_SECRET:"mock-secret",PAYPAL_MERCHANT_ID:merchant,RECEIPT_EMAIL_ENABLED:"true",RESEND_API_KEY:"mock-api-key-not-real",RECEIPT_FROM:"store@example.invalid"};
  const legal={...loadPolicy({},"sandbox"),version:"test-live-2"};
  const snapshot=contractSnapshot(legal,{sku,name:"Booth Camera",version:"70",bytes:3},1500);
  db.db.prepare("INSERT INTO purchases(id,session_hash,sku,mode,cents,created_at,paypal_order) VALUES(?,?,?,?,?,?,?)").run(id,"hash",sku,"live",1500,now,orderId);
  db.db.prepare("INSERT INTO purchase_contracts(purchase_id,policy_version,policy_digest,accepted_at,immediate_delivery,snapshot_json) VALUES(?,?,?,?,1,?)").run(id,legal.version,"a".repeat(64),now,JSON.stringify(snapshot));
  db.db.prepare("INSERT INTO receipt_outbox(purchase_id,recipient,sender,created_at,next_attempt_at) VALUES(?,?,?,?,?)").run(id,"buyer@example.invalid","store@example.invalid",now,0);
  let readings=0,sends=0,unexpected=0;
  const old=globalThis.fetch;
  globalThis.fetch=async(url,options={})=>{
    if(url.endsWith("/v1/oauth2/token"))return Response.json({access_token:"test-access"});
    if(url.endsWith("/"+orderId)&&options.method==="GET"){
      readings++;
      return Response.json({id:orderId,status:"COMPLETED",purchase_units:[{reference_id:id,payee:{merchant_id:merchant},payments:{captures:[{id:captureId,status:"COMPLETED",amount:{currency_code:"EUR",value:"15.00"}}]}}]});
    }
    if(url==="https://api.resend.com/emails"){sends++;return Response.json({id:"mock-message"});}
    unexpected++;throw Error("Unexpected request");
  };
  try{
    const jobs=[];await worker.scheduled({},env,{waitUntil(p){jobs.push(p);}});await Promise.all(jobs);
    assert.equal(readings,1);assert.equal(sends,1);assert.equal(unexpected,0);
    assert.equal(db.db.prepare("SELECT state FROM purchases WHERE id=?").get(id).state,"completed");
    assert.equal(db.db.prepare("SELECT state FROM receipt_outbox WHERE purchase_id=?").get(id).state,"accepted");
  }finally{globalThis.fetch=old;}
});

test("receipt migration is additive and idempotent on a database with historical purchases",()=>{
  const db=new DatabaseSync(":memory:");
  const schema=readFileSync(new URL("../schema.sql",import.meta.url),"utf8").split("-- Additive: does not modify previous orders")[0];
  db.exec(schema);
  db.prepare("INSERT INTO purchases(id,session_hash,sku,mode,cents,created_at) VALUES(?,?,?,?,?,?)").run("old","hash",sku,"sandbox",1500,1);
  for(const name of ["0002_checkout_disclosures.sql","0003_receipt_outbox.sql"]){
    const sql=readFileSync(new URL("../migrations/"+name,import.meta.url),"utf8");db.exec(sql);db.exec(sql);
  }
  assert.equal(db.prepare("SELECT cents FROM purchases WHERE id='old'").get().cents,1500);
  assert.equal(db.prepare("SELECT count(*) AS n FROM receipt_outbox").get().n,0);
  db.close();
});
