import uvicorn

from ai.classifier.app import (
    AnalyzeRequest,
    AnalyzeResponse,
    FileData,
    OcrFileResult,
    OcrPageResult,
    app,
)

__all__ = [
    "AnalyzeRequest",
    "AnalyzeResponse",
    "FileData",
    "OcrFileResult",
    "OcrPageResult",
    "app",
]

if __name__ == "__main__":
    uvicorn.run("ai.app:app", host="0.0.0.0", port=8000, reload=True)
