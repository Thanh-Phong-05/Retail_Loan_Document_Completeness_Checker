"""Validate original API ZIPs locally. No network, no credentials, no extraction of user-controlled paths."""
from pathlib import Path
import csv, json, hashlib, zipfile, io, re, xml.etree.ElementTree as ET

ROOT=Path(__file__).resolve().parent
def require(test, message):
    if not test: raise ValueError(message)

def sha(data):
    return hashlib.sha256(data).hexdigest()

def read_zip(raw):
    z=zipfile.ZipFile(io.BytesIO(raw))
    names=z.namelist()
    require(len(names)==len(set(names)) and z.testzip() is None, "CRC/duplicate")
    return z

def paragraphs(doc):
    word=read_zip(doc)
    tree=ET.fromstring(word.read("word/document.xml"))
    return ["".join(x.itertext()) for x in tree.findall(".//{*}p")]

def inspect(raw):
    z=read_zip(raw)
    require(sorted(z.namelist())==["evidence.csv","evidence.json","manifest.json","report.docx"],"schema 1.3")
    manifest=json.loads(z.read("manifest.json").decode("utf-8-sig"))
    require(manifest["sha256"]=={n:sha(z.read(n)) for n in z.namelist() if n!="manifest.json"},"manifest hashes")
    data=json.loads(z.read("evidence.json").decode("utf-8-sig"))
    scope=data["scope"]
    meta=data["exportMetadata"]
    docs=data["documents"]
    require(meta["schemaVersion"]=="1.3" and meta["exportId"]==manifest["export_id"],"export ID")
    require(scope["applicationId"]==manifest["application_id"] and scope["dossierVersion"]==manifest["dossier_version"],"scope")
    require(docs and len(set(x["fileId"] for x in docs))==len(docs),"file count")
    reader=csv.DictReader(io.StringIO(z.read("evidence.csv").decode("utf-8-sig"),newline=""),strict=True)
    rows=list(reader)
    require(len(rows)==len(docs) and len(set(reader.fieldnames))==len(reader.fieldnames)==13,"CSV shape")
    byid={x["fileId"]:x for x in docs}
    require(set(x["fileId"] for x in rows)==set(byid),"CSV inventory")
    for row in rows:
        x=byid[row["fileId"]]
        require(None not in row and all(v is not None and not v.lstrip().startswith(("=","+","-","@")) for v in row.values()),"CSV cell")
        for key,value in row.items():
            expected=scope[key] if key in ("applicationId","dossierVersion") else x[key]
            require(value==("" if expected is None else str(expected)),f"CSV vs JSON {key}")
        require([page["number"] for page in x["pages"]]==list(range(1,x["pageCount"]+1)),"pages")
        for page in x["pages"]:
            require(page["sourcePageLink"]==f'/api/v1/dossiers/{scope["applicationId"]}/files/{x["fileId"]}/content#page={page["number"]}',"source link")
        if x["reviewerDecision"]:
            require(x["reviewAuditId"] and 1<=x["reviewerPageAnchor"]<=x["pageCount"],"review trace")
    text="\n".join(paragraphs(z.read("report.docx")))
    require("�" not in text and "LAB-REVIEW-" not in text+json.dumps(data),"placeholder or encoding")
    for token in [meta["exportId"],meta["exportedAt"],scope["policyVersion"],scope["completenessStatus"],scope["applicationId"],meta["disclaimer"],"BIÊN BẢN KIỂM TRA TÍNH ĐẦY ĐỦ HỒ SƠ"]:
        require(token and token in text,f"report missing {token}")
    if scope["snapshotId"]:
        require(all(scope[k] in text for k in ("snapshotId","snapshotSha256","sealedAt")),"snapshot")
    if scope["applicationId"].endswith("DEMO-03"):
        require("08/2026" in text and "INCOMPLETE" in text,"missing month")
    return data

def verify(folder):
    records=json.loads((folder/"index.json").read_bytes())
    require([r["id"] for r in records]==[f"DEMO-{i:02}" for i in range(1,12)],"11 scenarios")
    require(sorted(p.stem for p in folder.glob("*.zip"))==[r["id"] for r in records],"ZIP listing")
    for r in records:
        key=r["id"]
        raw=(folder/(key+".zip")).read_bytes()
        require(sha(raw)==r["sha256"],key+" ZIP hash")
        data=inspect(raw)
        require(data["scope"]["completenessStatus"]==r["status"],key+" status")
        require(sha((folder/"preview"/key/"readiness_report.pdf").read_bytes())==r["pdfSha256"],key+" PDF hash")
        print(key,"OK",r["status"])
    reference = json.loads(read_zip((folder/"DEMO-01.zip").read_bytes()).read("evidence.json").decode("utf-8-sig"))["scope"]
    require(reference["snapshotId"] and all(reference[k] == data["scope"][k] for k in
            ("applicationId", "dossierVersion", "snapshotId", "snapshotSha256")), "DEMO-11 snapshot")
    for line in (folder/"SHA256SUMS.txt").read_text("utf-8").splitlines():
        digest,name=line.split("  ",1)
        p=(folder/name).resolve()
        require(p.is_relative_to(folder.resolve()) and sha(p.read_bytes())==digest,"checksum "+name)

if __name__=="__main__":
    verify(ROOT)
