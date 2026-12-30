"""Deterministic playback of recorded events; this module has no live tool client."""

from __future__ import annotations

import hashlib
import json
from typing import Any, Literal, TypedDict
from uuid import UUID

from langgraph.graph import END, START, StateGraph
from pydantic import BaseModel, Field, model_validator


COUNTERS = (
    "runs", "authorizations", "toolCalls", "completed", "failed",
    "uncertain", "rejected", "unresolved", "orphanOutcomes",
)


class RecordedEvent(BaseModel):
    sequence: int = Field(gt=0)
    eventJson: str = Field(min_length=2, max_length=1_000_000)
    previousHash: str = Field(pattern=r"^[0-9a-f]{64}$")
    hash: str = Field(pattern=r"^[0-9a-f]{64}$")


class ReplayInput(BaseModel):
    schemaVersion: Literal[1]
    tenantId: UUID
    workspaceId: UUID
    after: int = Field(ge=0)
    headSequence: int = Field(ge=0)
    events: list[RecordedEvent] = Field(max_length=100)
    expectedState: dict[str, Any] | None = None
    expectedFingerprint: str | None = Field(default=None, pattern=r"^[0-9a-f]{64}$")

    @model_validator(mode="after")
    def check_recorded_chain(self) -> ReplayInput:
        if self.after > self.headSequence:
            raise ValueError("Replay start exceeds the ledger head")
        previous = None
        for index, event in enumerate(self.events):
            if event.sequence != self.after + index + 1 or event.sequence > self.headSequence:
                raise ValueError("Replay sequence is not continuous")
            if previous is not None and event.previousHash != previous:
                raise ValueError("Replay hash links do not match")
            digest = hashlib.sha256(
                (event.previousHash + "\n" + event.eventJson).encode("utf-8")
            ).hexdigest()
            if digest != event.hash:
                raise ValueError("Replay event hash does not match")
            try:
                payload = json.loads(event.eventJson)
            except json.JSONDecodeError as exc:
                raise ValueError("Replay event JSON is invalid") from exc
            if not isinstance(payload, dict) or payload.get("sequence") != event.sequence:
                raise ValueError("Replay event sequence does not match its payload")
            if not isinstance(payload.get("type"), str) or not isinstance(payload.get("details"), dict):
                raise ValueError("Replay event shape is invalid")
            kind = payload["type"]
            details = payload["details"]
            required = {
                "RUN_STARTED": ("runId",),
                "AUTHORIZATION": ("actionId", "effect", "policyVersion", "tool"),
                "TOOL_INTENT": ("actionId", "tool"),
                "TOOL_OUTCOME": ("actionId", "status"),
                "TOOL_REJECTED": ("actionId", "code"),
            }
            if kind not in required or any(key not in details for key in required[kind]):
                raise ValueError("Replay event type or details are invalid")
            if kind == "TOOL_OUTCOME" and details["status"] not in ("COMPLETED", "FAILED", "UNCERTAIN"):
                raise ValueError("Replay outcome status is invalid")
            previous = event.hash
        if self.expectedState is not None:
            if set(self.expectedState) - set(COUNTERS) - {"actions"}:
                raise ValueError("Expected state contains unsupported fields")
            for key, value in self.expectedState.items():
                if key == "actions":
                    if not isinstance(value, dict) or len(value) > 100 or any(
                        not isinstance(action, str) or not isinstance(status, str)
                        for action, status in value.items()
                    ):
                        raise ValueError("Expected action state is invalid")
                elif isinstance(value, bool) or not isinstance(value, int) or value < 0:
                    raise ValueError("Expected counter is invalid")
        return self


class ReplayGraphState(TypedDict):
    events: list[dict[str, Any]]
    stubs: dict[str, dict[str, Any]]
    index: int
    trajectory: list[dict[str, Any]]
    counters: dict[str, Any]
    pending: list[str]


def prepare(state: ReplayGraphState) -> dict[str, Any]:
    stubs = {}
    for event in state["events"]:
        if event["type"] == "TOOL_OUTCOME":
            details = event["details"]
            stubs[details["actionId"]] = {
                "status": details["status"],
                "response": details.get("response"),
                "errorCode": details.get("errorCode"),
            }
    return {"stubs": stubs}


def play_event(state: ReplayGraphState) -> dict[str, Any]:
    event = state["events"][state["index"]]
    details = event["details"]
    kind = event["type"]
    entry: dict[str, Any] = {"sequence": event["sequence"], "type": kind}
    counters = state["counters"].copy()
    counters["actions"] = counters["actions"].copy()
    pending = state["pending"].copy()
    if kind == "RUN_STARTED":
        counters["runs"] += 1
        entry["runId"] = details["runId"]
    elif kind == "AUTHORIZATION":
        counters["authorizations"] += 1
        counters["actions"][details["actionId"]] = details["effect"]
        entry.update({key: details.get(key) for key in ("actionId", "effect", "policyVersion", "tool")})
    elif kind == "TOOL_INTENT":
        counters["toolCalls"] += 1
        action_id = details["actionId"]
        pending.append(action_id)
        counters["actions"][action_id] = "INTENDED"
        entry.update({"actionId": action_id, "tool": details.get("tool"),
                      "argumentsSha256": details.get("argumentsSha256"),
                      "stubbedResult": state["stubs"].get(action_id)})
    elif kind == "TOOL_OUTCOME":
        action_id = details["actionId"]
        status = details["status"]
        if action_id in pending:
            pending.remove(action_id)
        else:
            counters["orphanOutcomes"] += 1
        counters[{"COMPLETED": "completed", "FAILED": "failed", "UNCERTAIN": "uncertain"}[status]] += 1
        counters["actions"][action_id] = status
        entry.update({"actionId": action_id, "status": status, "latencyMillis": details.get("latencyMillis")})
    elif kind == "TOOL_REJECTED":
        counters["rejected"] += 1
        counters["actions"][details["actionId"]] = "REJECTED"
        entry.update({"actionId": details.get("actionId"), "code": details.get("code")})
    counters["unresolved"] = len(pending)
    return {"index": state["index"] + 1, "trajectory": state["trajectory"] + [entry],
            "counters": counters, "pending": pending}


def route(state: ReplayGraphState) -> str:
    return "play" if state["index"] < len(state["events"]) else END


workflow = StateGraph(ReplayGraphState)
workflow.add_node("prepare", prepare)
workflow.add_node("play", play_event)
workflow.add_edge(START, "prepare")
workflow.add_conditional_edges("prepare", route)
workflow.add_conditional_edges("play", route)
GRAPH = workflow.compile()


def replay_recorded(request: ReplayInput) -> dict[str, Any]:
    events = [json.loads(event.eventJson) for event in request.events]
    initial: ReplayGraphState = {
        "events": events, "stubs": {}, "index": 0, "trajectory": [],
        "counters": {**{key: 0 for key in COUNTERS}, "actions": {}}, "pending": [],
    }
    config = {"recursion_limit": 2 * len(events) + 10}
    first = GRAPH.invoke(initial, config=config)
    second = GRAPH.invoke(initial, config=config)
    state = first["counters"]
    trajectory = first["trajectory"]
    encoded = json.dumps({"trajectory": trajectory, "state": state},
                         sort_keys=True, separators=(",", ":"), ensure_ascii=False)
    fingerprint = hashlib.sha256(encoded.encode("utf-8")).hexdigest()
    differences = {
        key: {"expected": expected, "actual": state[key]}
        for key, expected in (request.expectedState or {}).items() if state[key] != expected
    }
    return {
        "mode": "recorded", "tenantId": str(request.tenantId), "workspaceId": str(request.workspaceId),
        "window": {"after": request.after, "headSequence": request.headSequence,
                   "eventCount": len(events),
                   "complete": request.after == 0 and request.after + len(events) == request.headSequence},
        "trajectory": trajectory, "state": state, "fingerprint": fingerprint,
        "reproducible": first["trajectory"] == second["trajectory"]
                        and first["counters"] == second["counters"],
        "comparison": {"matches": None if request.expectedState is None else not differences,
                       "differences": differences,
                       "fingerprintMatches": None if request.expectedFingerprint is None
                       else fingerprint == request.expectedFingerprint},
    }
