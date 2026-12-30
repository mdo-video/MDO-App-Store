import test from "node:test";
import assert from "node:assert/strict";
import {DatabaseSync} from "node:sqlite";
import {readFileSync} from "node:fs";
import worker,{products,validCapture,validCurrentCapture} from "../src/worker.mjs";
const sku="it.mdo.booth.camera", orderId="ORDER-1", captureId="CAPTURE-1", merchant="MERCHANT1";
const policy={schema:1,apps:{"Booth/Booth Camera":{mode:"paid",visible:true,priceCents:1500}}};
const catalog={schema:1,apps:[{repo:"Booth",name:"Booth Camera",package:sku,commercialMode:"paid",priceCents:1500,code:70,version:"70",bytes:3,sha256:"a".repeat(64),url:"https://github.com/mdo-video/Booth/releases/download/mdo-license-required/unavailable.apk"}]};
const origin="https://commerce.example.test", ua="__Host-mdo-license=";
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
function database(){
  const db=new DatabaseSync(":memory:");db.exec(readFileSync(new URL("../schema.sql",import.meta.url),"utf8"));
  return {prepare(sql){const stmt=db.prepare(sql);return {bind(...args){return {first:async()=>stmt.get(...args),run:async()=>stmt.run(...args)}}}}};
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
    res=await request("/checkout","POST",cookie,{sku,cents:"1"});assert.equal(res.status,303);assert.match(res.headers.get("location"),/sandbox.paypal.com/);
    await request("/checkout","POST",cookie,{sku});assert.equal(createCount,1);
    assert.equal((await request("/return?token="+orderId)).status,403);
    assert.equal((await request("/return?token="+orderId,"GET",cookie)).status,200);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);
    assert.equal((await request("/capture","POST",cookie,{order:orderId})).status,303);assert.equal(captureCount,1);
    res=await request("/download?sku="+sku,"GET",cookie);assert.equal(res.status,200);assert.match(await res.text(),/Nessun APK reale/);
    res=await request("/recover","POST","",{key:cookie.slice(ua.length)});assert.equal(res.status,303);assert.match(res.headers.get("set-cookie"),new RegExp(cookie));
    refunded=true;assert.equal((await request("/download?sku="+sku,"GET",cookie)).status,403);
  }finally{globalThis.fetch=old;}
});
