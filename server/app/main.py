from fastapi import FastAPI

app = FastAPI(title="Showhow server")


@app.get("/health")
def health() -> dict[str, str]:
    return {"status": "ok"}
