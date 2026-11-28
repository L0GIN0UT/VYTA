"""Worker settings, loaded from environment variables (and optional .env)."""

from __future__ import annotations

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Configuration for the worker.

    VLM_BASE_URL must point at a self-hosted OpenAI-compatible server
    (vLLM, llama.cpp server, Ollama). Hosted third-party APIs must not be used.
    """

    model_config = SettingsConfigDict(env_file=".env", extra="ignore")

    vlm_base_url: str = "http://localhost:11434"
    vlm_model: str = "local-vlm"
    vlm_timeout_s: float = Field(default=120.0, gt=0)
    vlm_api_key: str | None = None
    vlm_use_json_schema: bool = True
    vlm_max_tokens: int = Field(default=512, gt=0)
    vlm_max_repair_attempts: int = Field(default=1, ge=0, le=5)

    max_image_side_px: int = Field(default=1024, ge=64, le=4096)
    prompt_version: str = "dish_v1"

    poll_interval_s: float = Field(default=5.0, gt=0)
    log_level: str = "INFO"
