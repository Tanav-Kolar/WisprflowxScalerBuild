from __future__ import annotations

import logging
import time
from typing import Any, Callable

import httpx

from .config import RegistryConfig, SttProviderConfig

logger = logging.getLogger("showhow.server")

MAX_STT_BYTES = 1_048_576  # 1 MiB hard cap (Spec 04)


def _envelope(
    result: dict[str, Any] | None,
    error: str | None,
    provider: str,
    model: str,
    latency_ms: int,
) -> dict[str, Any]:
    return {
        "result": result,
        "error": error,
        "provider": provider,
        "model": model,
        "latency_ms": latency_ms,
        "tokens": {"in": 0, "out": 0},
    }


def _default_stt_client(cfg: SttProviderConfig) -> httpx.Client:
    return httpx.Client(timeout=cfg.timeout_s)


def run_stt(
    registry: RegistryConfig,
    audio_bytes: bytes,
    filename: str = "speech.wav",
    lang_hint: str | None = None,
    provider_override: str | None = None,
    http_client_factory: Callable[[SttProviderConfig], httpx.Client] | None = None,
) -> dict[str, Any]:
    """
    Proxies in-memory WAV audio to the configured STT provider (Sarvam saaras:v4).
    Privacy: NEVER logs or persists audio bytes or transcript text.
    """
    t0 = time.monotonic()

    if not audio_bytes:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info("endpoint=/v1/stt bytes=0 valid=false error=invalid latency_ms=%d", latency_ms)
        return _envelope(None, "invalid", provider_override or "", "", latency_ms)

    if len(audio_bytes) > MAX_STT_BYTES:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/stt bytes=%d valid=false error=too_large latency_ms=%d",
            len(audio_bytes),
            latency_ms,
        )
        return _envelope(None, "too_large", provider_override or "", "", latency_ms)

    stt_reg = registry.stt
    chain = stt_reg.candidate_chain(provider_override) if stt_reg else []
    if not chain:
        latency_ms = int((time.monotonic() - t0) * 1000)
        logger.info(
            "endpoint=/v1/stt provider=%s bytes=%d valid=false error=provider_error latency_ms=%d",
            provider_override or "",
            len(audio_bytes),
            latency_ms,
        )
        return _envelope(None, "provider_error", provider_override or "", "", latency_ms)

    last_error = "provider_error"
    last_provider = chain[0].name
    last_model = chain[0].model
    factory = http_client_factory or _default_stt_client

    for cfg in chain:
        last_provider = cfg.name
        last_model = cfg.model
        p_t0 = time.monotonic()
        try:
            headers: dict[str, str] = {}
            api_key = cfg.api_key()
            if api_key:
                headers["api-subscription-key"] = api_key

            data = {
                "model": cfg.model,
                "mode": cfg.mode,
                "language_code": (lang_hint or "").strip() or cfg.language_code,
            }
            files = {
                "file": (filename or "speech.wav", audio_bytes, "audio/wav"),
            }
            with factory(cfg) as client:
                resp = client.post(cfg.url, headers=headers, data=data, files=files)

            latency_ms = int((time.monotonic() - p_t0) * 1000)
            if resp.status_code < 200 or resp.status_code >= 300:
                last_error = "provider_error"
                logger.info(
                    "endpoint=/v1/stt provider=%s model=%s bytes=%d status=%d valid=false error=%s latency_ms=%d",
                    cfg.name,
                    cfg.model,
                    len(audio_bytes),
                    resp.status_code,
                    last_error,
                    latency_ms,
                )
                continue

            payload = resp.json()
            transcript = str(payload.get("transcript", "")).strip()
            detected_lang = str(payload.get("language_code") or payload.get("lang") or "unknown")
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d text_len=%d valid=true latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                len(transcript),
                latency_ms,
            )
            return _envelope(
                result={"text": transcript, "lang": detected_lang},
                error=None,
                provider=cfg.name,
                model=cfg.model,
                latency_ms=latency_ms,
            )
        except (httpx.TimeoutException, TimeoutError):
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "timeout"
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d valid=false error=timeout latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                latency_ms,
            )
        except Exception:
            latency_ms = int((time.monotonic() - p_t0) * 1000)
            last_error = "provider_error"
            logger.info(
                "endpoint=/v1/stt provider=%s model=%s bytes=%d valid=false error=provider_error latency_ms=%d",
                cfg.name,
                cfg.model,
                len(audio_bytes),
                latency_ms,
            )

    total_ms = int((time.monotonic() - t0) * 1000)
    return _envelope(None, last_error, last_provider, last_model, total_ms)
