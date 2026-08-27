"""Allow ``python -m jobclean`` to invoke the CLI."""

from jobclean.cli import main

if __name__ == "__main__":
    raise SystemExit(main())
