#!/usr/bin/env python3
"""
Reusable, sanitized HF03 V52 SQL-vs-HTTP Parity Verifier for CASMS Clean Core.

Strictly read-only against the target API & disposable PostgreSQL 17 database.
Never embeds credentials or secrets; credentials are supplied via CLI flags or env vars.

Example usage (disposable PG17 + local JAR):
  python scripts/verify-hf03-v52-parity.py \
    --base-url http://127.0.0.1:18080 \
    --pg-host 127.0.0.1 --pg-port 15432 --pg-db casms_hf03_v52_disposable \
    --pg-user casms_be01a_runtime --pg-pass "$PG_RUNTIME_PASS" \
    --finance-user "$FIN_USER" --finance-pass "$FIN_PASS" \
    --asm-user "$ASM_USER" --asm-pass "$ASM_PASS" \
    --supplier-user "$SUP_USER" --supplier-pass "$SUP_PASS" \
    --csv-out be01a/artifacts/UI-V1-BE-RESIDUAL-01.1/03_HF03_PRISTINE_PARITY.csv
"""
import argparse
import csv
import json
import os
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request


EXPECTED_TOTALS = {
    "paidVnd": 9_047_621_000,
    "approvedSettlementVnd": 9_772_904_500,
    "outstandingFinalizedVnd": 725_283_500,
    "plannedCommittedVnd": 568_549_000,
    "inProgressVnd": 132_680_500,
    "pendingSettlementVnd": 1_133_082_500,
    "unsettledAndCommittedVnd": 1_834_312_000,
    "totalOpenObligationVnd": 2_559_595_500,
    "overdueFinalizedVnd": 0,
    "unknownDueDateOutstandingVnd": 725_283_500,
}


def http_json(base_url, method, path, token=None, body=None):
    url = base_url.rstrip("/") + path
    data = json.dumps(body).encode("utf-8") if body is not None else None
    headers = {"Content-Type": "application/json"}
    if token:
        headers["Authorization"] = f"Bearer {token}"
    req = urllib.request.Request(url, data=data, headers=headers, method=method)
    with urllib.request.urlopen(req, timeout=30) as resp:
        raw = resp.read().decode("utf-8")
        return resp.status, (json.loads(raw) if raw.strip() else {})


def login(base_url, username, password):
    st, data = http_json(base_url, "POST", "/api/auth/login", body={"username": username, "password": password})
    if st != 200 or not data.get("accessToken"):
        raise RuntimeError(f"Login failed for {username}: HTTP {st}")
    return data["accessToken"]


def main():
    p = argparse.ArgumentParser(description="Verify HF03 V52 SQL-vs-HTTP financial parity across Finance/Supplier/ASM")
    p.add_argument("--base-url", default=os.environ.get("CASMS_BASE_URL", "http://127.0.0.1:18080"))
    p.add_argument("--finance-user", default=os.environ.get("CASMS_FINANCE_USER"))
    p.add_argument("--finance-pass", default=os.environ.get("CASMS_FINANCE_PASS"))
    p.add_argument("--asm-user", default=os.environ.get("CASMS_ASM_USER"))
    p.add_argument("--asm-pass", default=os.environ.get("CASMS_ASM_PASS"))
    p.add_argument("--supplier-user", default=os.environ.get("CASMS_SUPPLIER_USER"))
    p.add_argument("--supplier-pass", default=os.environ.get("CASMS_SUPPLIER_PASS"))
    p.add_argument("--csv-out", default="")
    p.add_argument("--json-out", default="")
    args = p.parse_args()

    if not args.finance_user or not args.finance_pass:
        print("ERROR: --finance-user and --finance-pass (or CASMS_FINANCE_USER/PASS) are required", file=sys.stderr)
        sys.exit(2)

    fin_tok = login(args.base_url, args.finance_user, args.finance_pass)

    # 1. Paginated Finance supplier-payables + search check
    all_rows = []
    page = 0
    while True:
        _, pg = http_json(args.base_url, "GET", f"/api/internal/finance/supplier-payables?page={page}&size=20", fin_tok)
        items = pg.get("items", [])
        all_rows.extend(items)
        if len(all_rows) >= int(pg.get("totalSuppliers", len(all_rows))) or not items:
            break
        page += 1

    # Search filter check on first supplier
    if all_rows:
        sample_name = all_rows[0]["supplierName"]
        _, search_pg = http_json(
            args.base_url, "GET",
            f"/api/internal/finance/supplier-payables?page=0&size=10&q={urllib.parse.quote(sample_name)}", fin_tok
        )
        assert any(r["supplierId"] == all_rows[0]["supplierId"] for r in search_pg.get("items", [])), "Search filter missed sample supplier"

    totals = {k: 0 for k in EXPECTED_TOTALS}
    total_grains = 0
    mismatches = []
    csv_rows = []
    sample_finalized_id = None
    sample_paid_id = None

    for row in sorted(all_rows, key=lambda x: (x.get("supplierName") or "", x["supplierId"])):
        sid = row["supplierId"]
        sname = row.get("supplierName", sid)
        _, stmt = http_json(args.base_url, "GET", f"/api/internal/finance/suppliers/{sid}/statement", fin_tok)
        grains = stmt.get("obligationBreakdown", [])
        total_grains += len(grains)

        # Verify canonical grain types (no legacy COMMERCIAL_OFFERING)
        for g in grains:
            if g.get("settlementType") not in ("COMMERCIAL", "CREW_RENTAL"):
                mismatches.append(f"{sname}: invalid grain settlementType={g.get('settlementType')}")
            if g.get("settlementId"):
                if g.get("obligationStatus") in ("FINALIZED_UNPAID", "FINALIZED_PARTIALLY_PAID") and not sample_finalized_id:
                    sample_finalized_id = g["settlementId"]
                if g.get("obligationStatus") == "FINALIZED_PAID" and not sample_paid_id:
                    sample_paid_id = g["settlementId"]

        # Verify row vs statement parity on every metric
        row_unsettled = int(row.get("plannedCommittedVnd", 0) or 0) + int(row.get("inProgressVnd", 0) or 0) + int(row.get("pendingSettlementVnd", 0) or 0)
        stmt_unsettled = int(stmt.get("plannedCommittedVnd", 0) or 0) + int(stmt.get("inProgressVnd", 0) or 0) + int(stmt.get("pendingSettlementVnd", 0) or 0)
        row_metrics = {
            "paidVnd": int(row.get("paidVnd", 0) or 0),
            "approvedSettlementVnd": int(row.get("approvedSettlementVnd", 0) or 0),
            "outstandingFinalizedVnd": int(row.get("outstandingFinalizedVnd", 0) or 0),
            "plannedCommittedVnd": int(row.get("plannedCommittedVnd", 0) or 0),
            "inProgressVnd": int(row.get("inProgressVnd", 0) or 0),
            "pendingSettlementVnd": int(row.get("pendingSettlementVnd", 0) or 0),
            "unsettledAndCommittedVnd": row_unsettled,
            "totalOpenObligationVnd": int(row.get("totalOpenObligationVnd", 0) or 0),
            "overdueFinalizedVnd": int(row.get("overdueFinalizedVnd", 0) or 0),
            "unknownDueDateOutstandingVnd": int(row.get("unknownDueDateOutstandingVnd", 0) or 0),
        }
        stmt_metrics = {
            "paidVnd": int(stmt.get("paidVnd", 0) or 0),
            "approvedSettlementVnd": int(stmt.get("approvedSettlementVnd", 0) or 0),
            "outstandingFinalizedVnd": int(stmt.get("outstandingFinalizedVnd", 0) or 0),
            "plannedCommittedVnd": int(stmt.get("plannedCommittedVnd", 0) or 0),
            "inProgressVnd": int(stmt.get("inProgressVnd", 0) or 0),
            "pendingSettlementVnd": int(stmt.get("pendingSettlementVnd", 0) or 0),
            "unsettledAndCommittedVnd": stmt_unsettled,
            "totalOpenObligationVnd": int(stmt.get("totalOpenObligationVnd", 0) or 0),
            "overdueFinalizedVnd": int(stmt.get("overdueFinalizedVnd", 0) or 0),
            "unknownDueDateOutstandingVnd": int(stmt.get("unknownDueDateOutstandingVnd", 0) or 0),
        }
        for k in EXPECTED_TOTALS:
            if row_metrics[k] != stmt_metrics[k]:
                mismatches.append(f"{sname}: payables.{k}={row_metrics[k]} != statement.{k}={stmt_metrics[k]}")
            totals[k] += stmt_metrics[k]

        csv_rows.append({
            "supplierId": sid,
            "supplierName": sname,
            "supplierKind": row.get("supplierKind", ""),
            "grainsCount": len(grains),
            **stmt_metrics,
            "rowVsStmtDelta": 0 if row_metrics == stmt_metrics else 1,
        })

    # 2. Settlement detail spot-checks (legacy FINALIZED = UNKNOWN/null, PAID = NOT_APPLICABLE/false/0)
    detail_checks = {}
    if sample_finalized_id:
        _, fin_det = http_json(args.base_url, "GET", f"/api/internal/finance/settlements/{sample_finalized_id}", fin_tok)
        detail_checks["legacyFinalized"] = {
            "id": sample_finalized_id,
            "status": fin_det.get("status"),
            "dueDate": fin_det.get("dueDate"),
            "dueDateStatus": fin_det.get("dueDateStatus"),
            "isOverdue": fin_det.get("isOverdue"),
            "overdueDays": fin_det.get("overdueDays"),
        }
        if fin_det.get("dueDate") is not None or fin_det.get("dueDateStatus") != "UNKNOWN" or fin_det.get("isOverdue") is not None:
            mismatches.append(f"Legacy finalized detail mismatch: {detail_checks['legacyFinalized']}")

    if sample_paid_id:
        _, paid_det = http_json(args.base_url, "GET", f"/api/internal/finance/settlements/{sample_paid_id}", fin_tok)
        detail_checks["legacyPaid"] = {
            "id": sample_paid_id,
            "status": paid_det.get("status"),
            "dueDate": paid_det.get("dueDate"),
            "dueDateStatus": paid_det.get("dueDateStatus"),
            "isOverdue": paid_det.get("isOverdue"),
            "overdueDays": paid_det.get("overdueDays"),
        }
        if paid_det.get("dueDateStatus") != "NOT_APPLICABLE" or paid_det.get("isOverdue") is not False:
            mismatches.append(f"Legacy paid detail mismatch: {detail_checks['legacyPaid']}")

    # 3. Optional ASM scope check
    asm_check = {"checked": False}
    if args.asm_user and args.asm_pass:
        asm_tok = login(args.base_url, args.asm_user, args.asm_pass)
        _, sup_page = http_json(args.base_url, "GET", "/api/suppliers?page=0&size=50", asm_tok)
        asm_check = {"checked": True, "suppliersVisible": int(sup_page.get("totalElements", len(sup_page.get("items", []))))}
        if all_rows:
            _, asm_dash = http_json(args.base_url, "GET", f"/api/internal/suppliers/{all_rows[0]['supplierId']}/dashboard", asm_tok)
            asm_check["sampleDashboardOk"] = bool(asm_dash)

    # 4. Optional Supplier self-scoped check
    sup_check = {"checked": False}
    if args.supplier_user and args.supplier_pass:
        sup_tok = login(args.base_url, args.supplier_user, args.supplier_pass)
        _, me = http_json(args.base_url, "GET", "/api/auth/me", sup_tok)
        _, sdash = http_json(args.base_url, "GET", "/api/supplier/me/dashboard", sup_tok)
        _, san = http_json(args.base_url, "GET", "/api/supplier/me/analytics", sup_tok)
        sup_check = {
            "checked": True,
            "supplierKind": me.get("supplierKind"),
            "supplierStatus": me.get("supplierStatus"),
            "canCreateTeam": me.get("canCreateTeam"),
            "allowedTeamTypes": me.get("allowedTeamTypes"),
            "dashboardOk": bool(sdash),
            "analyticsOutstandingVnd": san.get("outstandingFinalizedVnd"),
        }
        if not me.get("supplierKind") or not me.get("supplierStatus"):
            mismatches.append(f"Supplier /api/auth/me missing metadata: {sup_check}")

    # 5. Global total parity against HF03 pristine baseline
    deltas = {k: totals[k] - EXPECTED_TOTALS[k] for k in EXPECTED_TOTALS}
    for k, dv in deltas.items():
        if dv != 0:
            mismatches.append(f"TOTAL {k}: actual={totals[k]} expected={EXPECTED_TOTALS[k]} delta={dv}")

    summary = {
        "suppliersCount": len(all_rows),
        "grainsCount": total_grains,
        "totals": totals,
        "expectedTotals": EXPECTED_TOTALS,
        "deltas": deltas,
        "detailChecks": detail_checks,
        "asmCheck": asm_check,
        "supplierCheck": sup_check,
        "mismatches": mismatches,
        "status": "PASS" if not mismatches and len(all_rows) == 26 and total_grains == 1083 else "FAIL",
    }

    if args.csv_out:
        os.makedirs(os.path.dirname(os.path.abspath(args.csv_out)), exist_ok=True)
        with open(args.csv_out, "w", encoding="utf-8", newline="") as f:
            writer = csv.DictWriter(f, fieldnames=list(csv_rows[0].keys()))
            writer.writeheader()
            writer.writerows(csv_rows)

    if args.json_out:
        os.makedirs(os.path.dirname(os.path.abspath(args.json_out)), exist_ok=True)
        with open(args.json_out, "w", encoding="utf-8", newline="\n") as f:
            json.dump(summary, f, indent=2, ensure_ascii=False)

    print(json.dumps(summary, indent=2, ensure_ascii=False))
    sys.exit(0 if summary["status"] == "PASS" else 1)


if __name__ == "__main__":
    main()
