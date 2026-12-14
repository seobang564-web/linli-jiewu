#!/usr/bin/env python3
"""Run week-5 checks against a temporary MySQL schema on the deployment host."""
from pathlib import Path
from verify_week5 import Verification
from verify_mysql import main


if __name__ == "__main__":
    raise SystemExit(main(verifier_type=Verification, week=5,
                         expected_hash_file=Path(__file__).with_name("expected-jar-sha256.txt"),
                         environment_overrides={"BORROW_EXPIRY_CRON": "*/1 * * * * *"}))
