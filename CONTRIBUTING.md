# Contributing to Agentfone

Thanks for your interest in contributing to **Agentfone**!

## Project Layout

- `app/` — Android Jetpack Compose client (Kotlin, Material 3, Room, OkHttp WebSocket, Retrofit).
- `server/` — Python 3.11+ FastAPI autonomous coding agent server, tool executor, sandbox, and test suite.

## Development Setup

### Python Server (`server/`)
```bash
cd server
python -m venv .venv
# Windows: .\.venv\Scripts\Activate.ps1
# Linux/macOS: source .venv/bin/activate
pip install -r requirements.txt
pytest -v
```

### Android App (`app/`)
Requires JDK 17+ and Android SDK (compileSdk 36).
```bash
./gradlew :app:testDebugUnitTest
./gradlew :app:assembleDebug
```

## Guidelines

1. **Keep secrets out of Git**: Never commit `.env`, API keys, auth tokens, keystores, or personal IPs.
2. **Keep Python server files pure ASCII**: Avoid smart quotes or em-dashes in `server/envo/*.py` so copy/paste and Windows `cp1252` environments never hit encoding issues.
3. **Preserve security boundaries**: Any new tool in `server/envo/tools.py` must enforce `PathSandbox`, secret redaction, and explicit JSON Schema `properties` + `required` arrays.
4. **Test before opening a PR**: Run `pytest -v` in `server/` and `./gradlew :app:testDebugUnitTest` / `assembleDebug` when modifying Android code.
5. **Focused PRs**: Keep pull requests scoped to one feature or bug fix with a clear description and reproduction steps.

## License

By contributing to Agentfone, you agree that your contributions will be licensed under the [Apache License 2.0](LICENSE).
