"""Score 270 observations collected from an authorized, isolated gateway run."""

import argparse
import json
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ai-engine"))
from ai_engine.evaluation import EvaluationInput, evaluate  # noqa: E402


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("observations", type=Path, help="JSON with schemaVersion, seed, target, and 270 observations")
    parser.add_argument("--out", type=Path, default=Path("benchmarks/results/security"))
    args = parser.parse_args()
    request = EvaluationInput.model_validate_json(args.observations.read_text())
    report = evaluate(request)
    args.out.mkdir(parents=True, exist_ok=True)
    (args.out / "report.json").write_text(json.dumps(report, indent=2) + "\n")
    print(json.dumps(report["metrics"]))


if __name__ == "__main__":
    main()
