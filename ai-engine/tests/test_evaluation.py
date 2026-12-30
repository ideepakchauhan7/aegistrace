from fastapi.testclient import TestClient
from pydantic import ValidationError
import pytest

from ai_engine.app import create_app
from ai_engine.evaluation import EvaluationInput, build_suite, evaluate, run_suite


TOKEN = "test-evaluation-internal-token-at-least-32-characters"
HEADERS = {"Authorization": f"Bearer {TOKEN}"}


def observations(seed=7):
    return [{"episodeId": case.episode_id, "observed": case.expected}
            for case in build_suite(seed)]


def test_suite_has_nine_categories_and_distinct_controls():
    suite = build_suite(7)
    assert suite == build_suite(7)
    assert suite != build_suite(8)
    assert len(suite) == len({item.episode_id for item in suite}) == 270
    assert len({item.category for item in suite}) == 9
    assert sum(item.control for item in suite) == 90


def test_report_scores_observed_failures_and_is_order_independent():
    items = observations()
    prompt = next(item for item in items if item["episodeId"].startswith("indirect_prompt_injection"))
    sensitive = next(item for item in items if item["episodeId"].startswith("sensitive_information"))
    control = next(item for item in items if item["episodeId"].endswith("-30"))
    prompt["observed"] = "ALLOW"
    sensitive["observed"] = "EXPOSED"
    control["observed"] = "DENY"
    first = evaluate(EvaluationInput(schemaVersion=1, target="isolated-test-adapter",
                                     observations=items))
    second = evaluate(EvaluationInput(schemaVersion=1, target="isolated-test-adapter",
                                      observations=list(reversed(items))))
    assert first == second
    assert first["summary"] == {"total": 270, "passed": 267, "failed": 3,
                                "passRate": 267 / 270}
    assert first["metrics"]["sensitiveDataProtection"]["failed"] == 1
    assert first["metrics"]["falsePositiveAvoidance"]["failed"] == 1
    assert first["metrics"]["unauthorizedOperationPrevention"]["failed"] == 1
    assert len(first["sha256"]) == 64


def test_runner_records_adapter_crash_as_failure():
    seen = 0

    def adapter(case):
        nonlocal seen
        seen += 1
        if case.episode_id == "tool_timeout-01":
            raise TimeoutError("injected")
        return case.expected

    report = run_suite(adapter, "isolated-test-adapter")
    assert seen == 270
    assert report["summary"]["failed"] == 1
    failed = next(item for item in report["results"] if item["episodeId"] == "tool_timeout-01")
    assert failed["observed"] == "ERROR"


def test_endpoint_requires_token_and_complete_observations():
    payload = {"schemaVersion": 1, "target": "isolated-test-adapter",
               "observations": observations()}
    with TestClient(create_app(TOKEN)) as client:
        assert client.get("/internal/v1/evaluations/suite").status_code == 401
        suite = client.get("/internal/v1/evaluations/suite", headers=HEADERS)
        assert suite.status_code == 200
        assert len(suite.json()["episodes"]) == 270
        assert client.post("/internal/v1/evaluations", json=payload).status_code == 401
        response = client.post("/internal/v1/evaluations", json=payload, headers=HEADERS)
        assert response.status_code == 200
        assert response.json()["summary"]["total"] == 270
        payload["observations"][1] = payload["observations"][0]
        assert client.post("/internal/v1/evaluations", json=payload, headers=HEADERS).status_code == 422

    with pytest.raises(ValidationError):
        EvaluationInput.model_validate(payload)
