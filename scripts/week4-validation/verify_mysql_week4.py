#!/usr/bin/env python3
"""Week 4 disposable MySQL verification. Production tables are read for schema only."""
from pathlib import Path
import sys

legacy = Path(__file__).resolve().parents[1] / "week3-validation"
if legacy.is_dir():
    sys.path.insert(0, str(legacy))
from verify_mysql import main
from verify_week4 import Verification


if __name__ == "__main__":
    raise SystemExit(main(verifier_type=Verification, week=4,
                         expected_hash_file=Path(__file__).with_name("expected-jar-sha256.txt"),
                         environment_overrides={"BORROW_EXPIRY_CRON": "*/1 * * * * *"}))
