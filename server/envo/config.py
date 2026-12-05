# -*- coding: utf-8 -*-
"""Configuration and .envo/settings.json loader for Envo AgentGpt."""

from __future__ import annotations

import json
import os
from pathlib import Path
from typing import Any, Literal

from pydantic import BaseModel, Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class PermissionRule(BaseModel):
    tool: str
    pattern: str = "*"


class HookDefinition(BaseModel):
    command: str
    timeout_sec: int = 10
    tools: list[str] = Field(default_factory=lambda: ["*"])


class McpServerConfig(BaseModel):
    name: str
    transport: Literal["stdio", "http", "sse"] = "stdio"
    command: list[str] = Field(default_factory=list)
    url: str | None = None
    headers: dict[str, str] = Field(default_factory=dict)
    env: dict[str, str] = Field(default_factory=dict)
    enabled: bool = True


class ProjectSettings(BaseModel):
    allow: list[PermissionRule] = Field(default_factory=list)
    deny: list[PermissionRule] = Field(default_factory=list)
    sensitive_path_allowlist: list[str] = Field(default_factory=list)
    hooks: dict[str, list[HookDefinition]] = Field(default_factory=dict)
    mcp_servers: list[McpServerConfig] = Field(default_factory=list)
    verify_commands: list[str] = Field(default_factory=list)


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    llm_base_url: str = Field(default="https://api.openai.com/v1", alias="LLM_BASE_URL")
    llm_api_key: str = Field(default="", alias="LLM_API_KEY")
    llm_model: str = Field(default="", alias="LLM_MODEL")
    llm_planner_model: str = Field(default="", alias="LLM_PLANNER_MODEL")
    llm_fallback_base_url: str = Field(default="", alias="LLM_FALLBACK_BASE_URL")
    llm_fallback_api_key: str = Field(default="", alias="LLM_FALLBACK_API_KEY")
    llm_fallback_model: str = Field(default="", alias="LLM_FALLBACK_MODEL")

    envo_auth_token: str = Field(default="", alias="ENVO_AUTH_TOKEN")
    envo_workspace_root: str = Field(default=".", alias="ENVO_WORKSPACE_ROOT")
    envo_tool_mode: Literal["native", "prompt"] = Field(default="native", alias="ENVO_TOOL_MODE")
    envo_max_context_tokens: int = Field(default=32000, alias="ENVO_MAX_CONTEXT_TOKENS")
    envo_min_context_tokens: int = Field(default=8000, alias="ENVO_MIN_CONTEXT_TOKENS")
    envo_dynamic_context_budget: bool = Field(default=True, alias="ENVO_DYNAMIC_CONTEXT_BUDGET")
    envo_auto_context_pruning: bool = Field(default=True, alias="ENVO_AUTO_CONTEXT_PRUNING")
    envo_prune_trigger_ratio: float = Field(default=0.70, alias="ENVO_PRUNE_TRIGGER_RATIO")
    envo_prune_keep_recent_blocks: int = Field(default=6, alias="ENVO_PRUNE_KEEP_RECENT_BLOCKS")
    envo_permission_mode: Literal["ask", "accept-edits", "plan", "auto"] = Field(
        default="ask", alias="ENVO_PERMISSION_MODE"
    )
    envo_shell: Literal["auto", "powershell", "bash", "wsl"] = Field(
        default="auto", alias="ENVO_SHELL"
    )
    envo_host: str = Field(default="127.0.0.1", alias="ENVO_HOST")
    envo_port: int = Field(default=8765, alias="ENVO_PORT")
    envo_db_path: str = Field(default="./.envo/envo.db", alias="ENVO_DB_PATH")
    envo_max_iterations: int = Field(default=100, alias="ENVO_MAX_ITERATIONS")
    envo_max_run_commands_per_turn: int = Field(default=0, alias="ENVO_MAX_RUN_COMMANDS_PER_TURN")
    envo_max_turn_cost_usd: float = Field(default=0.0, alias="ENVO_MAX_TURN_COST_USD")
    envo_tool_output_max_chars: int = Field(default=4500, alias="ENVO_TOOL_OUTPUT_MAX_CHARS")
    envo_context_mode_offload_chars: int = Field(default=1200, alias="ENVO_CONTEXT_MODE_OFFLOAD_CHARS")
    envo_deferred_tool_search: bool = Field(default=True, alias="ENVO_DEFERRED_TOOL_SEARCH")
    envo_command_timeout_sec: int = Field(default=90, alias="ENVO_COMMAND_TIMEOUT_SEC")
    envo_stream_idle_timeout_sec: float = Field(default=90.0, alias="ENVO_STREAM_IDLE_TIMEOUT_SEC")
    envo_thinking_enabled: bool = Field(default=False, alias="ENVO_THINKING_ENABLED")
    envo_auto_adaptive_thinking: bool = Field(default=True, alias="ENVO_AUTO_ADAPTIVE_THINKING")
    envo_fast_max_output_tokens: int = Field(default=0, alias="ENVO_FAST_MAX_OUTPUT_TOKENS")
    envo_edit_max_output_tokens: int = Field(default=0, alias="ENVO_EDIT_MAX_OUTPUT_TOKENS")
    envo_think_max_output_tokens: int = Field(default=0, alias="ENVO_THINK_MAX_OUTPUT_TOKENS")
    envo_post_edit_diagnostics: bool = Field(default=True, alias="ENVO_POST_EDIT_DIAGNOSTICS")
    envo_auto_learn_memory: bool = Field(default=True, alias="ENVO_AUTO_LEARN_MEMORY")
    envo_full_rdp_access: bool = Field(default=False, alias="ENVO_FULL_RDP_ACCESS")

    @property
    def workspace_path(self) -> Path:
        return Path(os.path.realpath(os.path.expanduser(self.envo_workspace_root)))

    @property
    def db_path(self) -> Path:
        p = Path(self.envo_db_path)
        if not p.is_absolute():
            p = self.workspace_path / p
        p.parent.mkdir(parents=True, exist_ok=True)
        return p


def settings_file_path(workspace_root: Path) -> Path:
    return workspace_root / ".envo" / "settings.json"


def load_project_settings(workspace_root: Path) -> ProjectSettings:
    path = settings_file_path(workspace_root)
    if not path.exists():
        return ProjectSettings()
    try:
        raw: dict[str, Any] = json.loads(path.read_text(encoding="utf-8"))
        return ProjectSettings.model_validate(raw)
    except Exception:
        return ProjectSettings()


def save_project_settings(workspace_root: Path, project_settings: ProjectSettings) -> None:
    path = settings_file_path(workspace_root)
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(
        json.dumps(project_settings.model_dump(mode="json"), indent=2) + "\n",
        encoding="utf-8",
    )
