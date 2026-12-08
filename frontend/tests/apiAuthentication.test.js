import assert from "node:assert/strict";
import { afterEach, test } from "node:test";
import axios from "axios";
import { applyApiCredentials, clearApiCredentials, setApiCredentials } from "../src/services/apiAuthentication.js";

afterEach(clearApiCredentials);

function client() {
  const baseURL = "http://localhost:18087";
  const api = axios.create({ baseURL });
  api.interceptors.request.use((config) => applyApiCredentials(config, baseURL));
  // Exercise Axios's real request pipeline without a server or response logging.
  api.defaults.adapter = async (config) => ({ data: config, status: 200, headers: {}, config });
  return api;
}

test("anonymous file request has no Authorization", async () => {
  const { data } = await client().get("/api/v1/dossiers/TEST/files/FILE/content");
  assert.equal(data.headers.get("Authorization"), undefined);
});

test("file Blob request uses Basic credentials, including UTF-8", async () => {
  setApiCredentials("cán-bộ", "synthetic-password");
  const { data } = await client().get("/api/v1/dossiers/TEST/files/FILE/content", { responseType: "blob" });
  assert.equal(data.headers.get("Authorization"), `Basic ${Buffer.from("cán-bộ:synthetic-password").toString("base64")}`);
  assert.equal(data.responseType, "blob");
});

test("logout clears credentials on an existing client", async () => {
  const api = client();
  setApiCredentials("fixture-user", "synthetic-password");
  await api.get("/first");
  clearApiCredentials();
  assert.equal((await api.get("/second")).data.headers.get("Authorization"), undefined);
});

test("a new invalid login cannot retain the previous account", async () => {
  setApiCredentials("fixture-user", "synthetic-password");
  assert.throws(() => setApiCredentials("bad:user", "synthetic-password"));
  assert.equal((await client().get("/file")).data.headers.get("Authorization"), undefined);
});

test("configured credentials cannot be sent to another origin", async () => {
  setApiCredentials("fixture-user", "synthetic-password");
  await assert.rejects(client().get("https://unrelated.invalid/file"));
});

test("same-origin development proxy accepts relative file URLs", () => {
  setApiCredentials("fixture-user", "synthetic-password");
  const headers = new axios.AxiosHeaders();
  applyApiCredentials({url:"/api/v1/dossiers/TEST/files/FILE/content", baseURL:"", headers}, "", "http://127.0.0.1:5179");
  assert.match(headers.get("Authorization"), /^Basic /);
  assert.throws(() => applyApiCredentials({url:"https://unrelated.invalid/file", headers}, "", "http://127.0.0.1:5179"));
});
