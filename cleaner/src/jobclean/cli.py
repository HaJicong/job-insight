"""Command-line entrypoint for jobclean."""

from __future__ import annotations

import argparse
import sys
from pathlib import Path

from jobclean.exporters import build_ai_ready, build_clean_schema, write_clean_schema
from jobclean.io import read_export_file, read_sqlite, write_json
from jobclean.pipeline import clean_records
from jobclean.reports import build_report, iter_in_scope, report_to_text, write_report


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(description="JobClean ETL CLI")
    sub = parser.add_subparsers(dest="command", required=True)

    clean = sub.add_parser("clean", help="Clean a jobclaw export and write results")
    src = clean.add_mutually_exclusive_group(required=True)
    src.add_argument("--input", help="Path to a jobclaw export JSON file")
    src.add_argument("--db", help="Path to a jobclaw SQLite database")
    clean.add_argument(
        "--source",
        default=None,
        help="Filter by source name when reading from SQLite (e.g. tencent)",
    )
    clean.add_argument(
        "--all-versions",
        action="store_true",
        help="When reading from SQLite, include historical record versions too",
    )
    clean.add_argument("--output", required=True, help="Cleaned-records output path (JSON)")
    clean.add_argument(
        "--in-scope-output",
        default=None,
        help="Optional path for the in-scope subset (JSON)",
    )
    clean.add_argument(
        "--ai-ready-output",
        default=None,
        help="Optional path for the compact AI-ready in-scope subset (JSON)",
    )
    clean.add_argument(
        "--clean-schema-output",
        default=None,
        help="Optional path for final project clean schema rows (.json, .jsonl, or .csv)",
    )
    clean.add_argument(
        "--use-llm",
        action="store_true",
        help="Use the configured LLM to repair low-quality segmentations "
        "(reads MIMO_API_KEY etc. from the environment; off by default)",
    )
    clean.add_argument(
        "--report",
        default=None,
        help="Optional path to write the JSON quality report",
    )
    clean.set_defaults(handler=handle_clean)
    return parser


def handle_clean(args: argparse.Namespace) -> int:
    if args.input:
        records = read_export_file(Path(args.input))
    else:
        records = read_sqlite(
            Path(args.db),
            source=args.source,
            latest_only=not args.all_versions,
        )

    llm_client = None
    if args.use_llm:
        # Imported lazily so the default (pure-rule) path never needs httpx
        # or any LLM configuration present.
        from jobclean.llm import get_client, load_llm_config

        config = load_llm_config()
        if not config.api_key.strip():
            # Fail fast: a blank key means every LLM call would silently
            # degrade to the rule fallback, so the run would look like it used
            # the LLM while doing nothing. Surface it instead of hiding it.
            raise RuntimeError(
                "--use-llm was given but MIMO_API_KEY is empty. Set it in the "
                "same shell (export MIMO_API_KEY=tp-...) and retry, or drop "
                "--use-llm to run pure-rule segmentation."
            )
        llm_client = get_client(config)
        print(f"LLM segmentation fallback enabled (provider={config.provider}, "
              f"model={config.model})")

    cleaned = clean_records(records, llm_client=llm_client)
    written = write_json(cleaned, Path(args.output))
    print(f"Wrote {written} cleaned records to {args.output}")

    if args.in_scope_output:
        in_scope = iter_in_scope(cleaned)
        n = write_json(in_scope, Path(args.in_scope_output))
        print(f"Wrote {n} in-scope records to {args.in_scope_output}")

    if args.ai_ready_output:
        ai_ready = build_ai_ready(cleaned)
        n = write_json(ai_ready, Path(args.ai_ready_output))
        print(f"Wrote {n} AI-ready records to {args.ai_ready_output}")

    if args.clean_schema_output:
        clean_schema = build_clean_schema(cleaned)
        n = write_clean_schema(clean_schema, Path(args.clean_schema_output))
        print(f"Wrote {n} clean-schema records to {args.clean_schema_output}")

    report = build_report(cleaned)
    if args.report:
        write_report(report, Path(args.report))
        print(f"Wrote report to {args.report}")
    print()
    print(report_to_text(report))
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        return int(args.handler(args))
    except (RuntimeError, ValueError) as exc:
        print(str(exc), file=sys.stderr)
        return 2


if __name__ == "__main__":
    raise SystemExit(main())
