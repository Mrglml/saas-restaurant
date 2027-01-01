"""Generate per-service MySQL accounts without logging secrets. Run once per environment."""
import argparse
import os
from pathlib import Path
import secrets

SERVICES = "system org infra member marketing trade product supply pay insight".split()


def generate(target, local):
    target = Path(target)
    target.mkdir(mode=0o700, parents=True, exist_ok=False)
    hosts = ("127.0.0.1", "localhost") if local else ("%",)
    sql = []
    for service in SERVICES:
        account = "svc_" + service
        schema = "saas_" + service
        password = secrets.token_hex(32)
        # MySQL schema grants treat underscore as a wildcard unless escaped.
        grant = schema.replace("_", "\\_")
        if not local:
            sql.append(f"CREATE DATABASE IF NOT EXISTS `{schema}` CHARACTER SET utf8mb4;")
        for host in hosts:
            user = f"'{account}'@'{host}'"
            sql.append(f"CREATE USER {user} IDENTIFIED BY '{password}';")
            sql.append("GRANT SELECT, INSERT, UPDATE, DELETE, CREATE, ALTER, INDEX, DROP, REFERENCES "
                       f"ON `{grant}`.* TO {user};")
        (target / (service + ".env")).write_text(
            f"DB_USERNAME={account}\nDB_PASSWORD={password}\n", encoding="ascii")
    (target / "init.sql").write_text("\n".join(sql) + "\n", encoding="ascii")


    if not local:
        # Only this file is bind-mounted into MySQL. The containing directory stays owner-only.
        (target / "init.sql").chmod(0o644)


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--local", action="store_true", help="Existing databases on loopback only")
    parser.add_argument("--target", default=str(Path(__file__).resolve().parent / "db-private"))
    args = parser.parse_args()
    os.umask(0o077)
    generate(args.target, args.local)
