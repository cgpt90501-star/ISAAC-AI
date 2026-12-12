"""Read-only Exness account smoke test. Backend use only; never run in Android."""
import json
from .read_only_client import ExnessReadOnlyClient, ExnessReadOnlyConfig


def main() -> None:
    config = ExnessReadOnlyConfig.from_environment()
    account = ExnessReadOnlyClient(config).read_account()
    # This CLI is for controlled backend smoke testing only. Avoid dumping the
    # complete account response, which may contain more information than needed.
    safe_fields = ("account_id", "currency", "balance", "equity", "leverage", "margin")
    print(json.dumps({key: account.get(key) for key in safe_fields if key in account}))


if __name__ == "__main__":
    main()
