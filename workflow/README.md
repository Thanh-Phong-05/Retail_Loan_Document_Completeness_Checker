# Camunda 8.5 workflow

Run the isolated, version-matched Camunda 8.5 stack from the repository root:

```powershell
docker compose -p confirm85it -f docs/testing/confirm-camunda85.compose.yaml up -d
```

Set `CAMUNDA_ENABLED=true` and `CAMUNDA_DEPLOY_WORKFLOW=true` before starting Spring Boot. The application packages and deploys `retail_loan_process.bpmn` and `retail_loan_completeness.dmn` during startup. The BPMN process ID is `retail-loan-document-completeness`; its OCR worker calls the local FastAPI service at `http://localhost:8000`.

The isolated stack uses Zeebe gRPC at `127.0.0.1:27500`, Zeebe REST at `http://127.0.0.1:18088`, Operate at `http://127.0.0.1:18091`, and Tasklist at `http://127.0.0.1:18092`. Do not use the legacy root Compose stack, which pins Camunda 8.2 and is incompatible with the Spring Camunda 8.5 client.
