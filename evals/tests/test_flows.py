import json
from pathlib import Path

import jsonschema
import pytest

REPO_ROOT = Path(__file__).resolve().parents[2]
FLOWS_DIR = REPO_ROOT / "flows"
SCHEMA_PATH = FLOWS_DIR / "flow.schema.json"


def _load_schema() -> dict:
    return json.loads(SCHEMA_PATH.read_text(encoding="utf-8"))


def test_flow_schema_is_valid_draft_2020_12():
    schema = _load_schema()
    jsonschema.Draft202012Validator.check_schema(schema)


def test_all_bundled_flows_validate_against_schema():
    schema = _load_schema()
    validator = jsonschema.Draft202012Validator(schema)
    flow_files = sorted(p for p in FLOWS_DIR.glob("*.json") if p.name != "flow.schema.json")
    assert flow_files, "Expected at least one flow JSON file in /flows"
    assert any(p.name == "settings-text-size.json" for p in flow_files)

    for flow_path in flow_files:
        data = json.loads(flow_path.read_text(encoding="utf-8"))
        errors = list(validator.iter_errors(data))
        assert not errors, f"{flow_path.name} failed schema validation: {errors}"


def test_schema_rejects_unknown_fields():
    schema = _load_schema()
    validator = jsonschema.Draft202012Validator(schema)
    sample = json.loads((FLOWS_DIR / "settings-text-size.json").read_text(encoding="utf-8"))
    sample["unexpectedField"] = True
    with pytest.raises(jsonschema.ValidationError):
        validator.validate(sample)
