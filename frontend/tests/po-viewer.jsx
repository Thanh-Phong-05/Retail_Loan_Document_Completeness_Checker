// Local test harness: actual group viewer/client -> real Java Basic filter/repositories/disk (H2).
import React, { useEffect, useState } from "react";
import { createRoot } from "react-dom/client";
import DocumentPreviewCanvas from "../src/components/DocumentPreviewCanvas";
import { setApiCredentials, clearApiCredentials } from "../src/services/apiAuthentication";
import "../src/index.css";

function Harness() {
  const [fixture, setFixture] = useState(null);
  const [role, setRole] = useState("anonymous");
  const [file, setFile] = useState(0);
  const [page, setPage] = useState(1);
  useEffect(() => { fetch("/api/v1/__file87_browser_fixture").then(r=>r.json()).then(setFixture); }, []);
  const selectRole = (value) => {
    clearApiCredentials();
    if (value !== "anonymous") setApiCredentials(value, fixture.password);
    setRole(value);
  };
  if (!fixture?.documents) return <p>Loading fixture</p>;
  const document = fixture.documents[file];
  return <main style={{maxWidth:1000,margin:"20px auto"}}>
    <h1>UNIT02-87 — Viewer với Java Backend thật</h1>
    <p>H2 và tài khoản tổng hợp chỉ dành cho kiểm thử. Không phải hệ thống đăng nhập nghiệm thu của nhóm.</p>
    <label>Quyền <select id="role" value={role} onChange={e=>selectRole(e.target.value)}>
      <option value="anonymous">Chưa xác thực</option><option value="customer-A">Chủ hồ sơ</option>
      <option value="customer-B">Khách hàng khác</option><option value="staff">OFFICER</option>
      <option value="review-only">REVIEWER</option>
    </select></label>{" "}
    <label>Tệp <select id="file" value={file} onChange={e=>{setFile(Number(e.target.value));setPage(1);}}>
      {fixture.documents.map((doc,index)=><option key={doc.fileId} value={index}>{doc.fileName}</option>)}
    </select></label>
    <DocumentPreviewCanvas key={`${role}-${file}`} applicationId={fixture.applicationId}
      applicantName="Synthetic fixture" document={document} currentPage={page}
      onPageChange={setPage} useMockApi={false} highlightPulse={false} />
  </main>;
}
createRoot(document.getElementById("root")).render(<Harness />);
