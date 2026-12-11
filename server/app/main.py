from __future__ import annotations

import logging
from typing import Any, Callable

from fastapi import FastAPI
from pydantic import BaseModel, Field

from .config import ProviderConfig, RegistryConfig, load_registry, resolve_planner_dir
from .planner import Contract, run_intent, run_step

logging.basicConfig(level=logging.INFO, format="%(levelname)s %(name)s: %(message)s")


class IntentBody(BaseModel):
    masked_text: str
    flows: list[dict[str, Any]] = Field(default_factory=list)
    provider: str | None = None


class StepBody(BaseModel):
    goal: str
    history: list[dict[str, Any]] = Field(default_factory=list)
    screen: dict[str, Any]
    device: str | None = None
    provider: str | None = None


def create_app(
    registry: RegistryConfig | None = None,
    contract: Contract | None = None,
    http_client_factory: Callable[[ProviderConfig], Any] | None = None,
) -> FastAPI:
    app = FastAPI(title="Showhow server")

    def get_registry() -> RegistryConfig:
        return registry if registry is not None else load_registry()

    def get_contract() -> Contract:
        return contract if contract is not None else Contract.load(resolve_planner_dir())

    @app.get("/health")
    def health() -> dict[str, str]:
        return {"status": "ok"}

    @app.get("/v1/providers")
    def list_providers() -> dict[str, Any]:
        reg = get_registry()
        usable = reg.usable_providers()
        usable_names = {p.name for p in usable}
        return {
            "default": reg.default if reg.default in usable_names else (usable[0].name if usable else None),
            "fallback": [name for name in reg.fallback if name in usable_names],
            "providers": [
                {
                    "name": p.name,
                    "model": p.model,
                    "timeout_s": p.timeout_s,
                }
                for p in usable
            ],
        }

    @app.post("/v1/intent")
    def post_intent(body: IntentBody) -> dict[str, Any]:
        return run_intent(
            get_registry(),
            get_contract(),
            masked_text=body.masked_text,
            flows=body.flows,
            provider_override=body.provider,
            http_client_factory=http_client_factory,
        )

    @app.post("/v1/step")
    def post_step(body: StepBody) -> dict[str, Any]:
        return run_step(
            get_registry(),
            get_contract(),
            goal=body.goal,
            history=body.history,
            screen=body.screen,
            device=body.device,
            provider_override=body.provider,
            http_client_factory=http_client_factory,
        )

    return app


app = create_app()
