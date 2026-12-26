"""Normalize only Firebase Android client config, never paste a Gemini key."""
import json, os, pathlib
raw=os.environ.get("MDO_AI_FIREBASE_CONFIG","").strip()
if raw:
    root=json.loads(raw)
    assert "private_key" not in root
    project=root["project_info"]
    client=next(c for c in root["client"] if c["client_info"].get("android_client_info",{}).get("package_name")=="it.mdovideo.ai")
    data={"appId":client["client_info"]["mobilesdk_app_id"],"projectId":project["project_id"],"projectNumber":project["project_number"],"firebaseClientKey":client["api_key"][0]["current_key"]}
    assert data["appId"].startswith("1:"+data["projectNumber"]+":android:")
    assert all(isinstance(v,str) and v for v in data.values())
    oauth=next((x["client_id"] for x in client.get("oauth_client",[]) if x.get("client_type")==3 and x.get("client_id","").endswith(".apps.googleusercontent.com")),None)
    if oauth:
        data["googleWebClientId"]=oauth
    path=pathlib.Path("mdo-ai/app/src/main/assets/firebase-cloud.json")
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_text(json.dumps(data))
else:
    print("Gemini not provisioned; offline remains available.")
