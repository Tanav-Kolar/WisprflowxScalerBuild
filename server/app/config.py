from __future__ import annotations

import os
import tomllib
from dataclasses import dataclass
from pathlib import Path


@dataclass(frozen=True)
class ProviderConfig:
    name: str
    base_url: str
    model: str
    api_key_env: str | None
    json_mode: str  # "json_schema" | "json_object" | "none"
    timeout_s: float

    def api_key(self) -> str | None:
        if not self.api_key_env:
            return None
        val = os.environ.get(self.api_key_env, "").strip()
        return val or None

    def is_usable(self) -> bool:
        return self.api_key_env is None or self.api_key() is not None


@dataclass(frozen=True)
class RegistryConfig:
    default: str
    fallback: list[str]
    providers: dict[str, ProviderConfig]

    def usable_providers(self) -> list[ProviderConfig]:
        return [p for p in self.providers.values() if p.is_usable()]

    def candidate_chain(self, requested: str | None) -> list[ProviderConfig]:
        if requested:
            cfg = self.providers.get(requested)
            return [cfg] if (cfg and cfg.is_usable()) else []
        ordered_names: list[str] = []
        for name in [self.default, *self.fallback]:
            if name and name not in ordered_names:
                ordered_names.append(name)
        return [
            self.providers[name]
            for name in ordered_names
            if name in self.providers and self.providers[name].is_usable()
        ]


def resolve_planner_dir() -> Path:
    env_dir = os.environ.get("SHOWHOW_PLANNER_DIR")
    if env_dir:
        return Path(env_dir)
    docker_dir = Path("/planner")
    if docker_dir.is_dir():
        return docker_dir
    return Path(__file__).resolve().parents[2] / "planner"


def resolve_providers_path() -> Path:
    env_path = os.environ.get("SHOWHOW_PROVIDERS_TOML")
    if env_path:
        return Path(env_path)
    return Path(__file__).resolve().parents[1] / "providers.toml"


def load_registry(path: Path | None = None) -> RegistryConfig:
    toml_path = path or resolve_providers_path()
    with toml_path.open("rb") as f:
        raw = tomllib.load(f)

    providers: dict[str, ProviderConfig] = {}
    for key, tbl in raw.get("providers", {}).items():
        name = str(tbl.get("name", key))
        providers[name] = ProviderConfig(
            name=name,
            base_url=str(tbl["base_url"]),
            model=str(tbl["model"]),
            api_key_env=str(tbl["api_key_env"]) if tbl.get("api_key_env") else None,
            json_mode=str(tbl.get("json_mode", "json_object")),
            timeout_s=float(tbl.get("timeout_s", 6.0)),
        )

    return RegistryConfig(
        default=str(raw.get("default", "")),
        fallback=[str(x) for x in raw.get("fallback", [])],
        providers=providers,
    )
