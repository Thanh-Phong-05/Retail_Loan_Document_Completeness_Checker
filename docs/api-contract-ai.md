# AI Service API Contract (Sprint 3)

## Endpoint
`POST /api/ai/analyze`

## Request Body
```json
{
  "applicationId": "APP001",
  "dossierVersion": 1,
  "files": [
    {
      "fileId": "FILE001",
      "fileName": "cccd.pdf",
      "storagePath": "C:/uploads/APP001/cccd.pdf"
    }
  ]
}