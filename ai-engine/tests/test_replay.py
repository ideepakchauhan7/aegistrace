import hashlib
import json
import socket
from uuid import uuid4

from fastapi.testclient import TestClient
from pydantic import ValidationError
import pytest

from ai_engine.app import create_app
from ai_engine.replay import ReplayInput, replay_recorded


TOKEN = "test-replay-internal-token-at-least-32-characters"


def recorded(*items):
    previous = "0" * 64
    events = []
    for sequence, (kind, details) in enumerate(items, 1):
        event_json = json.dumps({"at": "2026-12-30T00:00:00Z", "details": details,
                                 "principalId": str(uuid4()), "sequence": sequence, "type": kind},
                                sort_keys=True, separators=(",", ":"))
        digest = hashlib.sha256((previous + "\n" + event_json).encode()).hexdigest()
        events.append({"sequence": sequence, "eventJson": event_json,
                       "previousHash": previous, "hash": digest})
        previous = digest
    return {"schemaVersion": 1, "tenantId": str(uuid4()), "workspaceId": str(uuid4()),
            "after": 0, "headSequence": len(events), "events": events}


def example():
    action = str(uuid4())
    return recorded(
        ("RUN_STARTED", {"runId": str(uuid4())}),
        ("AUTHORIZATION", {"actionId": action, "effect": "ALLOW", "policyVersion": 3,
                           "tool": "read_status"}),
        ("TOOL_INTENT", {"actionId": action, "tool": "read_status", "argumentsSha256": "a" * 64}),
        ("TOOL_OUTCOME", {"actionId": action, "status": "COMPLETED", "latencyMillis": 12,
                          "response": {"content": [{"text": "ready"}]}, "errorCode": None}),
    )


def test_recorded_replay_uses_stub_and_reproduces_fingerprint():
    payload = example()
    action_id = json.loads(payload["events"][1]["eventJson"])["details"]["actionId"]
    payload["expectedState"] = {"runs": 1, "toolCalls": 1, "completed": 1, "unresolved": 0,
                                "actions": {action_id: "COMPLETED"}}
    with TestClient(create_app(TOKEN)) as client:
        first = client.post("/internal/v1/replays", json=payload,
                            headers={"Authorization": f"Bearer {TOKEN}"})
        second = client.post("/internal/v1/replays", json=payload,
                             headers={"Authorization": f"Bearer {TOKEN}"})
    assert first.status_code == 200
    result = first.json()
    assert result == second.json()
    assert result["mode"] == "recorded"
    assert result["reproducible"] is True
    assert result["window"]["complete"] is True
    assert result["comparison"]["matches"] is True
    assert result["state"]["actions"][action_id] == "COMPLETED"
    assert result["trajectory"][2]["stubbedResult"]["response"] == {"content": [{"text": "ready"}]}
    assert len(result["fingerprint"]) == 64

    payload["expectedFingerprint"] = result["fingerprint"]
    payload["expectedState"]["completed"] = 2
    with TestClient(create_app(TOKEN)) as client:
        compared = client.post("/internal/v1/replays", json=payload,
                               headers={"Authorization": f"Bearer {TOKEN}"})
    assert compared.json()["comparison"]["matches"] is False
    assert compared.json()["comparison"]["differences"]["completed"] == {"expected": 2, "actual": 1}
    assert compared.json()["comparison"]["fingerprintMatches"] is True


def test_replay_has_no_live_network_or_tool_side_effects(monkeypatch):
    def forbidden(*_args, **_kwargs):
        raise AssertionError("Replay attempted a socket connection")

    monkeypatch.setattr(socket.socket, "connect", forbidden)
    result = replay_recorded(ReplayInput.model_validate(example()))
    assert result["state"]["completed"] == 1
    assert result["state"]["unresolved"] == 0


def test_unresolved_intent_and_failed_outcome_are_explicit():
    first = str(uuid4())
    second = str(uuid4())
    payload = recorded(
        ("TOOL_INTENT", {"actionId": first, "tool": "read_status"}),
        ("TOOL_INTENT", {"actionId": second, "tool": "read_status"}),
        ("TOOL_OUTCOME", {"actionId": second, "status": "FAILED", "latencyMillis": 3,
                          "response": None, "errorCode": "DOWNSTREAM_ERROR"}),
    )
    result = replay_recorded(ReplayInput.model_validate(payload))
    assert result["state"]["toolCalls"] == 2
    assert result["state"]["failed"] == 1
    assert result["state"]["unresolved"] == 1
    assert result["state"]["actions"] == {first: "INTENDED", second: "FAILED"}
    assert result["trajectory"][0]["stubbedResult"] is None


def test_requires_internal_token_and_rejects_tampered_chain():
    payload = example()
    with TestClient(create_app(TOKEN)) as client:
        assert client.post("/internal/v1/replays", json=payload).status_code == 401
        assert client.post("/internal/v1/replays", json=payload,
                           headers={"Authorization": "Bearer wrong"}).status_code == 401
        payload["events"][1]["eventJson"] += " "
        assert client.post("/internal/v1/replays", json=payload,
                           headers={"Authorization": f"Bearer {TOKEN}"}).status_code == 422

    with pytest.raises(ValidationError):
        ReplayInput.model_validate(payload)


def test_rejects_unknown_recorded_outcome():
    payload = recorded(("TOOL_OUTCOME", {"actionId": str(uuid4()), "status": "SUCCESS"}))
    with pytest.raises(ValidationError):
        ReplayInput.model_validate(payload)


def test_rejects_invalid_expected_action_state():
    payload = example()
    payload["expectedState"] = {"actions": {"action": 1}}
    with pytest.raises(ValidationError):
        ReplayInput.model_validate(payload)
