// Configuration is owner-reviewed and belongs in the Worker environment, never
// in the public repository. Sandbox text is plainly marked as a simulation.
const fields = Object.freeze([
  "version", "sellerName", "sellerAddress", "sellerFiscalId", "supportEmail",
  "terms", "privacy", "withdrawal", "compatibility", "taxNotice", "delivery"
]);
const simulation=Object.freeze({
  version:"sandbox-1",
  sellerName:"MDO Store – commerciante di prova",
  sellerAddress:"Ambiente simulato",
  sellerFiscalId:"SIMULAZIONE",
  supportEmail:"test@example.invalid",
  terms:"Solo acquisti simulati. Nessun contratto commerciale reale.",
  privacy:"Dati di prova per il test tecnico.",
  withdrawal:"Nessun pagamento reale o diritto contrattuale è esercitato in questa simulazione.",
  compatibility:"APK per Android; nessuna distribuzione reale nell'ambiente di prova.",
  taxNotice:"Importi in euro simulati.",
  delivery:"La licenza è simulata e non consente il download di un APK reale."
});
export const immediateDeliveryText="Chiedo che la fornitura del contenuto digitale inizi subito, prima della scadenza del periodo di recesso. Prendo atto che, nei casi previsti dalla legge, perderò il diritto di recesso quando inizia il download. Restano impregiudicati gli altri diritti e rimedi previsti dalla legge.";
export const termsAcceptanceText="Ho letto le condizioni di vendita, le informazioni sul prodotto, il prezzo e l'informativa privacy, e accetto le condizioni di acquisto.";
export function loadPolicy(env,mode){
  if(mode==="sandbox")return simulation;
  // A separate gate preserves the launch block until the owner has reviewed
  // the disclosures and verified a durable confirmation delivery mechanism.
  if(env.CONTRACT_CONFIRMATION_READY!=="true"||typeof env.CHECKOUT_POLICY_JSON!=="string"||env.CHECKOUT_POLICY_JSON.length>32000)return null;
  let raw;
  try { raw=JSON.parse(env.CHECKOUT_POLICY_JSON); }catch{return null;}
  if(raw?.schema!==1||raw.ownerReviewed!==true)return null;
  const normalized={};
  for(const key of fields){
    const value=raw[key];
    if(typeof value!=="string"||!value.trim()||value.length>(["terms","privacy","withdrawal","compatibility","taxNotice","delivery"].includes(key)?6000:300)||/\b(REPLACE|TBD|DA COMPLETARE)\b/i.test(value))return null;
    normalized[key]=value.trim();
  }
  if(!/^[A-Za-z0-9._-]{1,60}$/.test(normalized.version)||!/^\S+@\S+\.\S+$/.test(normalized.supportEmail))return null;
  return Object.freeze(normalized);
}
export function contractSnapshot(policy,product,cents){
  return {
    policy,
    product:{sku:product.sku,name:product.name,
      members:(product.members||[product]).map(p=>({sku:p.sku,name:p.name,version:p.version??null,bytes:p.bytes??null}))},
    cents,currency:"EUR",termsAcceptanceText,immediateDeliveryText
  };
}
export function readSnapshot(row){
  try {
    const s=JSON.parse(row?.snapshot_json??"");
    return s?.policy&&s?.product&&Array.isArray(s.product.members)&&Number.isSafeInteger(s.cents)&&s.currency==="EUR"?s:null;
  }catch{return null;}
}
export function formatContract(snapshot,row,purchase){
  const p=snapshot.policy;
  const names=snapshot.product.members.map(m=>m.name+(m.version?" · versione "+m.version:"")).join("\n");
  return [
    purchase.state==="completed"?"MDO Store – conferma di acquisto":"MDO Store – condizioni dell'ordine",
    purchase.mode==="sandbox"?"SIMULAZIONE – nessun pagamento reale":"Acquisto di contenuti digitali",
    "Riferimento ordine: "+purchase.id,
    "Data accettazione: "+new Date(row.accepted_at).toISOString(),
    ...(purchase.completed_at?["Data pagamento verificato: "+new Date(purchase.completed_at).toISOString()]:[]),
    "Prodotto: "+snapshot.product.name,
    "Contenuti:\n"+names,
    "Importo: "+(snapshot.cents/100).toFixed(2)+" EUR",
    "Versione condizioni: "+row.policy_version,
    "Venditore: "+p.sellerName,
    "Sede: "+p.sellerAddress,
    "Identificativo fiscale: "+p.sellerFiscalId,
    "Assistenza: "+p.supportEmail,
    "Condizioni di vendita\n"+p.terms,
    "Prezzi e imposte\n"+p.taxNotice,
    "Compatibilità e funzionalità\n"+p.compatibility,
    "Fornitura\n"+p.delivery,
    "Recesso e rimedi\n"+p.withdrawal,
    "Privacy\n"+p.privacy,
    "Consenso registrato\n"+snapshot.termsAcceptanceText+"\n"+snapshot.immediateDeliveryText,
    "Questa è una conferma contrattuale, non un documento fiscale."
  ].join("\n\n");
}
