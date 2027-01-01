import {readSnapshot,formatContract} from "./checkout-disclosures.mjs";

const endpoint="https://api.resend.com/emails";
const RETRY_WINDOW=22*60*60*1000; // shorter than Resend's 24h deduplication window
const emailPattern=/^[A-Za-z0-9.!#$%&'*/+=?^_`{|}~-]+@[A-Za-z0-9-]+(?:\.[A-Za-z0-9-]+)+$/;
export const validEmail=value=>typeof value==="string"&&value.length<=254&&emailPattern.test(value);
export function receiptConfig(env){
  return env.RECEIPT_EMAIL_ENABLED==="true"&&typeof env.RESEND_API_KEY==="string"&&env.RESEND_API_KEY.length>10&&validEmail(env.RECEIPT_FROM)
    ?{sender:env.RECEIPT_FROM}:null;
}
export function payerEmail(order){
  // Never take a recipient from a request body or a query string.
  const a=order?.payment_source?.paypal?.email_address,b=order?.payer?.email_address;
  return validEmail(a)?a:validEmail(b)?b:null;
}
export const receiptRow=(env,id)=>env.DB.prepare("SELECT * FROM receipt_outbox WHERE purchase_id=?").bind(id).first();
export async function prepareReceipt(env,purchase,order,now=Date.now()){
  const cfg=receiptConfig(env);
  if(!cfg||purchase.mode!=="live"||purchase.state!=="pending")return null;
  let row=await receiptRow(env,purchase.id);
  if(row)return row;
  const recipient=payerEmail(order);
  if(!recipient)return null;
  await env.DB.prepare("INSERT OR IGNORE INTO receipt_outbox(purchase_id,recipient,sender,created_at,next_attempt_at) VALUES(?,?,?,?,?)")
    .bind(purchase.id,recipient,cfg.sender,now,now).run();
  return receiptRow(env,purchase.id);
}
export function receiptStatus(row){
  if(row?.state==="accepted")return "Conferma email affidata al servizio di invio.";
  if(row?.state==="needs_review")return "Invio email da verificare. Contatta l’assistenza; la conferma è scaricabile qui.";
  return "Conferma email in preparazione. Puoi scaricare subito la copia del contratto.";
}
export async function sendReceipt(env,id,now=Date.now()){
  if(!receiptConfig(env)||env.PAYPAL_ENV!=="live")return "disabled";
  // A stale/ambiguous attempt goes to manual review; never bypass idempotency expiry.
  await env.DB.prepare("UPDATE receipt_outbox SET state='needs_review',last_error='retry_window_elapsed',lease_token=NULL WHERE purchase_id=? AND state='queued' AND first_attempt_at IS NOT NULL AND first_attempt_at<=? AND lease_until<=?")
    .bind(id,now-RETRY_WINDOW,now).run();
  const lease=crypto.randomUUID();
  const row=await env.DB.prepare("UPDATE receipt_outbox SET attempts=attempts+1,first_attempt_at=COALESCE(first_attempt_at,?),lease_until=?,lease_token=? WHERE purchase_id=? AND state='queued' AND next_attempt_at<=? AND lease_until<=? AND EXISTS(SELECT 1 FROM purchases p WHERE p.id=receipt_outbox.purchase_id AND p.state='completed' AND p.mode='live' AND p.capture_id IS NOT NULL) RETURNING *")
    .bind(now,now+90000,lease,id,now,now).first();
  if(!row)return (await receiptRow(env,id))?.state??"missing";
  const finish=async(state,error=null,providerId=null)=>{
    const delay=Math.min(3600000,60000*2**Math.min(row.attempts-1,6));
    await env.DB.prepare("UPDATE receipt_outbox SET state=?,last_error=?,provider_id=?,accepted_at=?,next_attempt_at=?,lease_token=NULL,lease_until=0 WHERE purchase_id=? AND lease_token=?")
      .bind(state,error,providerId,state==="accepted"?now:null,now+delay,id,lease).run();
    return state;
  };
  const purchase=await env.DB.prepare("SELECT * FROM purchases WHERE id=? AND mode='live' AND state='completed' AND capture_id IS NOT NULL").bind(id).first();
  const contract=await env.DB.prepare("SELECT * FROM purchase_contracts WHERE purchase_id=?").bind(id).first();
  const snapshot=readSnapshot(contract);
  if(!purchase||!snapshot||snapshot.cents!==purchase.cents||contract.immediate_delivery!==1||!validEmail(row.recipient)||!validEmail(row.sender)||!validEmail(snapshot.policy.supportEmail))
    return finish("needs_review","invalid_contract_or_address");
  // The text and payload are deterministic across retries. No licence/recovery
  // token, PayPal credentials, browser cookie, or payment instrument is included.
  const body={
    from:"MDO Store <"+row.sender+">",to:[row.recipient],
    reply_to:snapshot.policy.supportEmail,
    subject:"MDO Store - Conferma di acquisto",
    text:formatContract(snapshot,contract,purchase)
  };
  let response;
  try {
    response=await fetch(endpoint,{method:"POST",headers:{
      Authorization:"Bearer "+env.RESEND_API_KEY,"Content-Type":"application/json",
      "Idempotency-Key":"mdo-contract/"+id
    },body:JSON.stringify(body),signal:AbortSignal.timeout(15000)});
  }catch{return finish("queued","transport");}
  if(!response.ok){
    const status=response.status;
    return finish(status===409||status===429||status>=500?"queued":"needs_review","http_"+status);
  }
  let providerId;
  try{providerId=(await response.json()).id;}catch{return finish("queued","invalid_response");}
  if(typeof providerId!=="string"||!providerId||providerId.length>128)return finish("queued","invalid_response");
  return finish("accepted",null,providerId);
}
export async function sendDueReceipts(env,now=Date.now()){
  if(!receiptConfig(env)||env.PAYPAL_ENV!=="live")return;
  const {results}=await env.DB.prepare("SELECT purchase_id FROM receipt_outbox WHERE state='queued' AND next_attempt_at<=? AND lease_until<=? ORDER BY next_attempt_at LIMIT 8").bind(now,now).all();
  // Sequential requests respect provider rate limits.
  for(const row of results)await sendReceipt(env,row.purchase_id,now);
}
