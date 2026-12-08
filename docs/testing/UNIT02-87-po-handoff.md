# UNIT02-87 — file access handoff after PO confirmation

PR base: develop `9ff48ef0c7db7c86cd0f960b7047db2483cd822c`. The task was originally prepared against `3f53c68a9d69155bdf2b1d32d6a30846c86bbae2`; its runtime and Postman Desktop evidence uses develop `5c0f5512d95a22c6f35754203a2ef689500655c7` plus the same task code. The newer AI/Worker changes are retained in this PR, but their full workflow has not been exercised.
PO rules were supplied by Thanh in this conversation: CUSTOMER reads/downloads their own dossier files; OFFICER reads/downloads all; REVIEWER has no file grant.

## API contract

`GET /api/v1/dossiers/{applicationId}/files/{fileId}`

The existing `/content` suffix remains an alias. Both routes apply identical authorization before looking up storage. A successful response contains original bytes, `application/pdf`, `image/png` or `image/jpeg`, `Content-Disposition: inline` and `Cache-Control: no-store`. A file must belong to the specified dossier, including when read by an officer. Missing dossier/file returns 404 to an authorized officer; a customer without ownership receives 403 without a storage lookup. Anonymous callers receive 401. `X-User`, `X-Role`, applicant name and the UI's selected role do not grant access.

## Trusted ownership

The nullable `applications.owner_subject` stores the verified Spring `Authentication.getName()` for a CUSTOMER's first upload. It is not accepted from multipart metadata. Provider identity names must be unique and stable; changing the identity namespace requires a reviewed identity migration. Comparison is exact, including case and accents, regardless of the SQL Server database collation.

The existing upload transaction locks the application before checking ownership. Only the same CUSTOMER may append another version to an owned application. Other customers, staff and anonymous callers cannot replace that application's documents or edit its metadata through upload. Failed uploads roll back database changes and delete newly staged files. A simultaneous first upload with the same primary key can fail; it cannot change ownership.

This file task preserves the group's existing upload behavior for new uploads without a CUSTOMER identity: they remain unassigned. It does not implement general upload authentication, global dossier-list/detail access control, confirm permissions or a lending decision. Those shared endpoints must not be advertised as secured by this change.

## Database rollout

Apply [unit02-87-file-ownership.sql](../db/unit02-87-file-ownership.sql) after the team's existing schema migrations and before starting this backend with `spring.jpa.hibernate.ddl-auto=validate`:

```powershell
sqlcmd -S localhost -E -C -X -b -d '<reviewed database>' -i '.\docs\db\unit02-87-file-ownership.sql' -v ExpectedDatabase="<reviewed database>"
```

The exact target must be reviewed; this is an example, not an instruction to change the team's live database. The migration is transactional, refuses a wrong database and refuses an incompatible preexisting column. Re-running it is safe. Existing rows retain NULL ownership. Do not backfill by applicant name or accept an arbitrary customer claiming an old application ID. OFFICER can read unassigned files; CUSTOMER cannot. Any future legacy backfill needs a verified account-to-application mapping.

Rollback: deploy the previous application while retaining the extra nullable column and its values. Do not drop the column to roll back code; that would discard ownership. Previously applied team migration files are unchanged.

## Authentication integration boundary

The group's Basic Auth filter is reused. Default group source currently contains OFFICER and REVIEWER sample accounts, **no real CUSTOMER account provider**. No production customer passwords or substitute login system are introduced here. The shared authentication owner must provision verified CUSTOMER principals with stable names before customer acceptance testing with real accounts. Never derive backend roles from the login tab, localStorage or custom identity headers.

The frontend adapter sends credentials entered by the user only to its configured Java API origin (or the same-origin Vite proxy). Credentials remain in page memory and are cleared on logout/role switch. Refresh requires credentials again. The displayed profile is still the team's UI shell, not proof of successful authentication. Requests are independently checked by the backend. Production Basic Auth requires HTTPS. The existing group's CSRF/login architecture is not redesigned by this task.

## Viewer integration

Use the existing `getDocumentContent()` client (`responseType: blob`). Create an object URL from the authenticated response, then give that URL to the PDF viewer, iframe or img; revoke it when the document changes/unmounts. The merged group viewer already uses this pattern. A direct cross-origin iframe/img URL cannot set the custom Basic header. Do not put credentials into URLs, disable frame protections or send Java credentials to the Python AI client. The latest AI upload client remains intact.

## Verification

`DossierFileOwnershipTests` starts a real HTTP server and uses actual HTTP Basic, production file scope, repositories and disk. Only its identity directory is replaced with generated test accounts; the OCR worker is replaced and Camunda disabled. It covers three MIME types, both routes, owner/officer success, foreign/customer-case/reviewer rejection, anonymous/forged-header rejection, wrong file membership, version retention, denied-upload cleanup and legacy NULL refusal. Test file bytes are synthetic signatures, not representative OCR data or a PDF-rendering acceptance fixture.

Run the same tests with H2:

```powershell
mvn -o '-Daether.syncContext.named.factory=noop' '-DargLine=-Xmx384m' '-Dtest=DossierFileOwnershipTests' test
```

The separate workspace harness `run-po-sql-verification.ps1` creates a fixed-name disposable SQL database, refuses reuse, applies the recorded synthetic team prerequisites and migrations, runs these HTTP scenarios with SQL Server and `validate`, and cleans only its own DB/login. It never changes RetailLoanDB or RetailLoanFile87_RestoreCheck. See the external evidence directory for measured results; passing H2 alone does not establish SQL or browser success.

## Remaining team acceptance

Provision real CUSTOMER identities in the shared authentication component; apply the reviewed migration to the team's agreed integration DB; run the viewer with those identities and the merged backend. This is separate from testing with generated identities. Develop already contains Duy's checklist/page-anchor changes; this task preserves that viewer. Full upload -> AI/OCR -> Camunda -> staff review testing remains a team integration step after merge. Jira evidence/status is maintained manually by Thanh.

Do not register a second unrelated `UserDetailsService` beside `ConfirmSecurityConfig.confirmUserDetailsService`; the shared authentication component should replace or compose that existing provider so one verified principal/role source is used.

## Local browser reproduction

Run `python frontend/tests/make_fixtures.py`, set `FILE87_PO_BROWSER=true`, then run Maven with `-Dtest=DossierFileBrowserIT#liveViewerBridge`. The opt-in test writes only its HTTP port to `target/file87-browser-ready.json`; generated credentials stay in the test directory's memory. In a second terminal, set `VITE_API_BASE_URL` to `http://127.0.0.1:<that port>` and `VITE_USE_MOCK_API=false`, then start Vite on `127.0.0.1:5179` and open `/tests/po-viewer.html`. The test-only bridge supplies synthetic accounts directly to the harness; it is absent from production artifacts. Create `target/file87-browser-stop` when finished and stop Vite. The test times out after eight minutes if not explicitly finished.

## Validation and evidence scope

- On the PR tree based on `9ff48ef`, 43 affected backend tests passed (41 regression tests plus 2 `DocumentResponseTest` checks), 6/6 Axios credential transport tests passed and the frontend production build passed. The build still reports a large-chunk warning. These checks use test doubles/H2 where configured and do not establish full SQL/AI/Camunda integration on this revision.
- On develop `5c0f551` plus the task code, the real main application, SQL Server and disk storage were exercised using the group's existing Basic Auth provider. Postman Desktop ran 9 requests / 25 assertions: 25 passed, 0 failed, 0 skipped and 0 errors. The 12 screenshots were attached to Jira UNIT02-87 by Thanh. They are referenced here, not bundled as source files.
- That Postman run covers OFFICER PDF, `/content` alias, PNG and JPEG (200 with correct MIME, inline disposition, no-store and nonempty bytes); REVIEWER (403); anonymous and forged identity headers (401); wrong dossier/file membership and absent file (404). Both 404 cases currently use the generic `DOSSIER_NOT_FOUND` response even when the dossier exists; the assertions verify HTTP status, not a distinct file error code.
- The same runtime's automated collection run also passed 25/25 checks and verified response SHA-256 against synthetic fixtures. The group's real portal previously rendered both PDF pages, PNG and JPEG; its download button saved a PDF whose SHA-256 matched the uploaded fixture. This used an isolated SQL database and OFFICER, not real CUSTOMER accounts.
- Earlier ownership HTTP scenarios passed on a separate SQL Server database with Hibernate validate (7 tables/70 columns), using generated test principals. Those results establish the tested ownership behavior, not availability of a shared CUSTOMER identity provider.

To reproduce the 9-request group-account run, import [UNIT02-87-group.postman_collection.json](UNIT02-87-group.postman_collection.json). Set `baseUrl`, the application/file IDs and passwords privately in Postman. `foreignFileId` must identify an existing file from another dossier. Do not export filled password values. The separate [PO policy collection](UNIT02-87-po.postman_collection.json) includes CUSTOMER cases to run when the shared provider supports them.

Re-run the affected backend checks:

```powershell
mvn -o '-Daether.syncContext.named.factory=noop' '-DargLine=-Xmx384m' '-Dtest=DossierControllerTests,DossierFileBasicAuthTests,DossierFileHttpTests,DossierFileOwnershipTests,DossierReadControllerTests,DossierSupplementControllerTests,DocumentResponseTest,DossierPersistenceServiceTest,DossierPersistenceServiceTests,DossierSupplementServiceTests,FileStorageServiceTests' test
```

From `frontend`, run `node --test tests/apiAuthentication.test.js` and `npm run build` after installing the locked dependencies.

The full project regression was not rerun for this PR. An earlier comparison on untouched develop `3f53c68` and the task candidate recorded the same 12 CORS/CSRF failures out of 16 checks. The earlier broad baseline attempt also exposed an `OcrAiClientIntegrationTest` requiring localhost:8000 and an F-drive sample path. These historical findings are not a current full-suite result on `9ff48ef`; no fully green project-wide regression or full AI/Camunda acceptance is claimed.
