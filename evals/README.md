# Showhow evals

Python package for the eval harness (minimal for now).

The eval set will hold **sanitized** screen recordings. `fixtures/private/` holds unsanitized material and is **never committed** (it is in `.gitignore`).

```
python3 -m venv .venv && . .venv/bin/activate
pip install -e '.[test]'
pytest
```
