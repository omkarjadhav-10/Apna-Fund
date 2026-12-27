# Only for the isolated B2-M4 compose project after the standard local seed.
$env:COMPOSE_PROJECT_NAME='apna-b2m4-waivers'
@"
INSERT INTO memberships (id, fund_id, user_id, role, active_from)
VALUES ('00000000-0000-0000-0000-000000000014','00000000-0000-0000-0000-000000000001',
        '00000000-0000-0000-0000-000000000004','VICE_ADMIN','2026-12-01')
ON CONFLICT (id) DO NOTHING;
"@ | docker compose -p apna-b2m4-waivers exec -T postgres psql -U postgres -d fund_db -v ON_ERROR_STOP=1
if ($LASTEXITCODE) { throw 'Fund fixture failed' }
@"
INSERT INTO charges (fund_id, membership_id, type, cycle_month, charge_date, amount)
SELECT '00000000-0000-0000-0000-000000000001', member::uuid, 'PENALTY','2026-12-01','2026-12-08',5000
FROM (VALUES ('00000000-0000-0000-0000-000000000012'), ('00000000-0000-0000-0000-000000000013')) AS targets(member)
WHERE NOT EXISTS (SELECT 1 FROM charges WHERE membership_id = member::uuid
                  AND type = 'PENALTY' AND cycle_month = '2026-12-01')
ON CONFLICT DO NOTHING;
"@ | docker compose -p apna-b2m4-waivers exec -T postgres psql -U postgres -d financial_db -v ON_ERROR_STOP=1
if ($LASTEXITCODE) { throw 'Financial fixture failed' }
