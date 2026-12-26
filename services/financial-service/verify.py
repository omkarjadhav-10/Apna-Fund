"""Run O2 on a disposable PostgreSQL 17 instance with the repository's M1 roles."""
from concurrent.futures import ThreadPoolExecutor
import json
import os
from pathlib import Path
import secrets
import subprocess
import time

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
NAME = "apna-o2-" + secrets.token_hex(6)
CHANGELOG = HERE / "src/main/resources/db/changelog"
env = os.environ.copy()
keys = ["POSTGRES_PASSWORD"] + [
    f"{service}_{role}_PASSWORD" for service in ("FINANCIAL", "IDENTITY", "FUND", "NOTIFICATION")
    for role in ("MIGRATION", "RUNTIME")]
env.update({key: secrets.token_hex(24) for key in keys})
env["LIQUIBASE_COMMAND_PASSWORD"] = env["FINANCIAL_MIGRATION_PASSWORD"]
env["PGPASSWORD"] = env["FINANCIAL_RUNTIME_PASSWORD"]


def docker(*args, stdin=None):
    proc = subprocess.run(["docker", *args], env=env, input=stdin, text=True,
                          capture_output=True, encoding="utf8", errors="replace", timeout=180)
    if proc.returncode:
        raise RuntimeError(proc.stdout + proc.stderr)
    return proc.stdout.strip()


def migrate(*options):
    docker("run", "--rm", "--network", "container:" + NAME,
           "-v", f"{CHANGELOG}:/liquibase/changelog:ro", "-e", "LIQUIBASE_COMMAND_PASSWORD",
           "liquibase/liquibase:4.31.1", "--url=jdbc:postgresql://127.0.0.1:5432/financial_db",
           "--username=financial_migration", "--changelog-file=changelog/db.changelog-master.sql",
           "update", *options)


def sql(statement):
    return docker("exec", "-i", "-e", "PGPASSWORD", NAME, "psql", "-XqAt",
                  "-v", "ON_ERROR_STOP=1", "-h", "127.0.0.1", "-U", "financial_runtime",
                  "-d", "financial_db", stdin=statement)


def expect(statement, value):
    actual = sql(statement)
    if actual != value:
        raise AssertionError(f"{statement}: expected {value}, got {actual}")


def verify():
    seed = json.loads((ROOT / "contracts/seed.json").read_text())
    access = json.loads((ROOT / "contracts/internal-v1.json").read_text())
    route = access["paths"]["/funds/{fundId}/access"]["get"]
    member = route["responses"]["200"]["content"]["application/json"]["examples"]["member"]["value"]
    fund, actor, key = seed["fundId"], seed["memberId"], seed["submitKey"]
    membership = member["membershipId"]
    month = seed["paidOn"][:7] + "-01"
    print(sql("select version(), current_user"))
    migrate()
    expect("select count(*) from fund_accounts", "0")
    expect("select count(*) from charges", "0")
    migrate("--context-filter=local-demo")
    migrate("--context-filter=local-demo")
    state = """
        SELECT fund_id, cash, outstanding_principal, reserved, waiting_exits, residual, opening_net
        FROM fund_accounts;
        SELECT fund_id, membership_id, type, status, cycle_month, charge_date,
               amount - paid_amount - waived_amount FROM charges;
        SELECT count(*) FROM ledger_entries;
        SELECT count(*) FROM operations;
    """
    initial = f"{fund}|0|0|0|0|0|0\n{fund}|{membership}|CONTRIBUTION|DUE|{month}|{month}|70000\n0\n0"
    expect(state, initial)
    print("PASS clean install, explicit seed and rerun, one 70000 paise due")
    sql(f"""
        BEGIN;
        DO $test$
        DECLARE op uuid; original uuid; other uuid := gen_random_uuid(); cmd text;
        BEGIN
            PERFORM 1 FROM fund_accounts WHERE fund_id = '{fund}' FOR UPDATE;
            BEGIN
                INSERT INTO charges (fund_id,membership_id,type,cycle_month,charge_date,amount)
                SELECT fund_id,membership_id,type,cycle_month,charge_date,amount FROM charges;
                RAISE EXCEPTION 'duplicate charge accepted';
            EXCEPTION WHEN unique_violation THEN NULL;
            END;
            INSERT INTO operations (fund_id,actor_id,route,request_digest,idempotency_key,transition_status)
            VALUES ('{fund}','{actor}','Submit','example','{key}','PENDING') RETURNING id INTO op;
            FOREACH cmd IN ARRAY ARRAY['example','changed'] LOOP
                BEGIN
                    INSERT INTO operations (fund_id,actor_id,route,request_digest,idempotency_key,transition_status)
                    VALUES ('{fund}','{actor}','Submit',cmd,'{key}','PENDING');
                    RAISE EXCEPTION 'duplicate key accepted';
                EXCEPTION WHEN unique_violation THEN NULL;
                END;
            END LOOP;
            INSERT INTO ledger_entries
                (fund_id,operation_id,entry_type,direction,amount,membership_id,source_type,source_id,effective_date)
            VALUES ('{fund}',op,'CONTRIBUTION','IN',70000,'{membership}','TEST',op,'{seed["paidOn"]}')
            RETURNING id INTO original;
            FOREACH cmd IN ARRAY ARRAY['UPDATE ledger_entries SET amount=1',
                                        'DELETE FROM ledger_entries','TRUNCATE ledger_entries'] LOOP
                BEGIN
                    EXECUTE cmd;
                    RAISE EXCEPTION 'runtime unexpectedly allowed %', cmd;
                EXCEPTION WHEN insufficient_privilege THEN NULL;
                END;
            END LOOP;
            IF (SELECT amount FROM ledger_entries WHERE id=original) IS DISTINCT FROM 70000 THEN
                RAISE EXCEPTION 'journal changed';
            END IF;
            INSERT INTO fund_accounts (fund_id) VALUES (other);
            BEGIN
                INSERT INTO ledger_entries (fund_id,operation_id,entry_type,direction,amount,
                                            source_type,source_id,effective_date)
                VALUES (other,op,'CONTRIBUTION','IN',70000,'TEST',op,'{seed["paidOn"]}');
                RAISE EXCEPTION 'foreign operation accepted';
            EXCEPTION WHEN foreign_key_violation THEN NULL;
            END;
            INSERT INTO ledger_entries (fund_id,operation_id,entry_type,direction,amount,
                                        source_type,source_id,effective_date,reverses_id)
            VALUES ('{fund}',op,'REVERSAL','OUT',70000,'TEST',op,'2026-12-11',original);
            BEGIN
                INSERT INTO ledger_entries (fund_id,operation_id,entry_type,direction,amount,
                                            source_type,source_id,effective_date,reverses_id)
                VALUES ('{fund}',op,'REVERSAL','OUT',70000,'TEST',op,'2026-12-11',original);
                RAISE EXCEPTION 'second reversal accepted';
            EXCEPTION WHEN unique_violation THEN NULL;
            END;
            IF (SELECT count(*) FROM ledger_entries) <> 2 OR
               (SELECT sum(CASE direction WHEN 'IN' THEN amount ELSE -amount END) FROM ledger_entries) <> 0
            THEN RAISE EXCEPTION 'reversal mismatch'; END IF;
        END $test$;
        ROLLBACK;
    """)
    expect(state, initial)
    print("PASS runtime SELECT/INSERT, UPDATE/DELETE/TRUNCATE denied (42501)")
    print("PASS duplicate charge/key, cross-fund FK, linked reversal, rollback")

    # Force a failed reconciliation after writing a projection. Disconnect aborts the transaction.
    try:
        sql("""
            BEGIN;
            UPDATE fund_accounts SET cash = 70000;
            DO $test$ BEGIN
                IF EXISTS (SELECT 1 FROM fund_accounts WHERE cash + outstanding_principal <> opening_net)
                THEN RAISE EXCEPTION 'unbalanced empty journal'; END IF;
            END $test$;
            COMMIT;
        """)
    except RuntimeError as exc:
        if "unbalanced empty journal" not in str(exc):
            raise
    else:
        raise AssertionError("Expected failed reconciliation")
    expect(state, initial)

    def reserve(test_key):
        sql(f"""
            BEGIN;
            SELECT id FROM fund_accounts WHERE fund_id = '{fund}' FOR UPDATE;
            INSERT INTO operations (fund_id,actor_id,route,request_digest,idempotency_key,transition_status)
            VALUES ('{fund}','{actor}','Submit','test','{test_key}','PENDING');
            UPDATE fund_accounts SET version = version + 1 WHERE fund_id = '{fund}';
            COMMIT;
        """)

    with ThreadPoolExecutor(max_workers=2) as pool:
        list(pool.map(reserve, [key, seed["confirmKey"]]))
    expect("SELECT version,cash,(SELECT count(*) FROM operations) FROM fund_accounts", "2|0|2")
    print("PASS unbalanced projection rollback and parallel distinct keys under fund lock")


if __name__ == "__main__":
    docker("run", "--rm", "-d", "--name", NAME, "--network", "none",
           *[arg for key in keys for arg in ("-e", key)],
           "-v", f"{ROOT / 'infrastructure/postgres/init.sh'}:/docker-entrypoint-initdb.d/10-services.sh:ro",
           "postgres:17")
    try:
        for attempt in range(90):
            try:
                docker("exec", NAME, "pg_isready", "-h", "127.0.0.1", "-U", "postgres")
                break
            except RuntimeError:
                time.sleep(1)
        else:
            raise RuntimeError("PostgreSQL did not start")
        verify()
    finally:
        docker("stop", "-t", "2", NAME)
