"""Local mirror of .github/workflows/ci.yml contracts-and-security-guard job.

Runs the same OpenAPI, AI schema, golden dataset, SQL schema, manifest
permission, and hardcoded-secret checks locally so the unified gate can be
verified without pushing to CI.
"""
import json
import pathlib
import re
import subprocess
import sys
import xml.etree.ElementTree as ET

import yaml

failures = []

# 1. OpenAPI 3.1 contract: exactly 16 operations with unique operationIds
openapi_path = pathlib.Path("backend/openapi/openapi.yaml")
spec = yaml.safe_load(openapi_path.read_text(encoding="utf-8"))
assert str(spec.get("openapi", "")).startswith("3.1"), "OpenAPI must be 3.1.x"
http_methods = {"get", "post", "put", "patch", "delete", "options", "head", "trace"}
operations = []
for path_key, path_item in (spec.get("paths") or {}).items():
    if not isinstance(path_item, dict):
        continue
    for method, op in path_item.items():
        if method.lower() in http_methods:
            operations.append((method.upper(), path_key, op.get("operationId")))
assert len(operations) == 16, f"Expected 16 operations, found {len(operations)}"
assert len({op[2] for op in operations}) == 16, "Duplicate operationId"
print(f"[OK] OpenAPI validated: {len(operations)} unique operations")

# 2. AI Output JSON Schema v1.0
ai_schema = json.loads(pathlib.Path("docs/contracts/AI_OUTPUT_SCHEMA_V1.json").read_text(encoding="utf-8"))
assert ai_schema.get("type") == "object"
assert ai_schema.get("additionalProperties") is False
assert ai_schema["properties"]["schemaVersion"]["const"] == "1.0"
print("[OK] AI_OUTPUT_SCHEMA_V1.json validated")

# 3. Golden Dataset v1: 12 unique cases
golden = json.loads(pathlib.Path("docs/contracts/GOLDEN_DATASET_V1.json").read_text(encoding="utf-8"))
cases = golden["cases"]
assert len(cases) == 12 and len({c["caseId"] for c in cases}) == 12
print(f"[OK] GOLDEN_DATASET_V1.json validated: {len(cases)} cases")

# 4. PostgreSQL V1 Initial Schema: 10 tables
sql_text = pathlib.Path("backend/db/schema/V1__initial_schema.sql").read_text(encoding="utf-8")
tables = re.findall(r"^\s*CREATE\s+TABLE\s+([a-zA-Z_][a-zA-Z0-9_]*)", sql_text, flags=re.IGNORECASE | re.MULTILINE)
assert len(tables) == 10, f"Expected 10 tables, found {len(tables)}"
print(f"[OK] V1__initial_schema.sql validated: {len(tables)} tables")

# 5. Zero ACCESS_BACKGROUND_LOCATION in any source AndroidManifest.xml
for manifest in sorted(pathlib.Path(".").rglob("AndroidManifest.xml")):
    if "build" in manifest.parts:
        continue
    for elem in ET.parse(manifest).getroot().iter():
        for attr_val in elem.attrib.values():
            if "ACCESS_BACKGROUND_LOCATION" in attr_val:
                failures.append(f"Forbidden permission in {manifest}")
print("[OK] Manifest guard: zero ACCESS_BACKGROUND_LOCATION")

# 5b. NFR-SEC-001: androidApp manifest must enforce a network security config
# whose base-config blocks cleartext traffic (loopback-only exceptions).
ANDROID_NS = "{http://schemas.android.com/apk/res/android}"
app_manifest = pathlib.Path("mobile/androidApp/src/main/AndroidManifest.xml")
app_root = ET.parse(app_manifest).getroot()
app_elem = app_root.find("application")
nsc_ref = app_elem.attrib.get(f"{ANDROID_NS}networkSecurityConfig") if app_elem is not None else None
if nsc_ref != "@xml/network_security_config":
    failures.append(f"{app_manifest}: application missing networkSecurityConfig (got {nsc_ref!r})")
nsc_path = pathlib.Path("mobile/androidApp/src/main/res/xml/network_security_config.xml")
nsc_root = ET.parse(nsc_path).getroot()
base_config = nsc_root.find("base-config")
if base_config is None or base_config.attrib.get("cleartextTrafficPermitted") != "false":
    failures.append(f"{nsc_path}: base-config must set cleartextTrafficPermitted=false")
cleartext_domains = {
    d.text
    for dc in nsc_root.findall("domain-config")
    if dc.attrib.get("cleartextTrafficPermitted") == "true"
    for d in dc.findall("domain")
}
if not cleartext_domains <= {"10.0.2.2", "localhost", "127.0.0.1"}:
    failures.append(f"{nsc_path}: unexpected cleartext domains {cleartext_domains}")
print("[OK] NFR-SEC-001 guard: cleartext blocked except loopback")

# 5c. NFR-I18N-001: en/uz/ru string resources must have identical key sets and
# matching positional format specifiers per key (no missing/extra translations).
def _string_map(path: pathlib.Path) -> dict:
    root = ET.parse(path).getroot()
    return {e.attrib["name"]: (e.text or "") for e in root.iter("string")}

fmt_pattern = re.compile(r"%\d+\$[sd]")
res_base = pathlib.Path("mobile/androidApp/src/main/res")
locales = {
    "en": _string_map(res_base / "values/strings.xml"),
    "uz": _string_map(res_base / "values-uz/strings.xml"),
    "ru": _string_map(res_base / "values-ru/strings.xml"),
}
en_keys = set(locales["en"])
for loc in ("uz", "ru"):
    missing = en_keys - set(locales[loc])
    extra = set(locales[loc]) - en_keys
    if missing or extra:
        failures.append(f"i18n parity ({loc}): missing={sorted(missing)} extra={sorted(extra)}")
    for key in en_keys & set(locales[loc]):
        if sorted(fmt_pattern.findall(locales["en"][key])) != sorted(fmt_pattern.findall(locales[loc][key])):
            failures.append(f"i18n format mismatch ({loc}): {key}")
print(f"[OK] NFR-I18N-001 guard: {len(en_keys)} keys identical across en/uz/ru")

# 6. Zero hardcoded AIza / sk- API keys in tracked source files
tracked = subprocess.check_output(["git", "ls-files"], text=True).splitlines()
secret_pattern = re.compile(
    r"(?<![A-Za-z0-9_])(?:AIza[0-9A-Za-z_-]{8,}|sk-(?:proj-|live-|test-)?[0-9A-Za-z_-]{12,})"
)
scanned = 0
for rel in tracked:
    if rel.startswith(("docs/", "SignalDoc/", ".github/workflows/")) or rel.endswith(".md"):
        continue
    p = pathlib.Path(rel)
    if not p.is_file():
        continue
    try:
        content = p.read_text(encoding="utf-8")
    except UnicodeDecodeError:
        continue
    scanned += 1
    for lineno, line in enumerate(content.splitlines(), start=1):
        if secret_pattern.search(line):
            failures.append(f"Potential hardcoded API key in {rel}:{lineno}")
print(f"[OK] Secret scan: {scanned} tracked files clean")

if failures:
    for msg in failures:
        print(f"[FAIL] {msg}", file=sys.stderr)
    sys.exit(1)
print("ALL CONTRACT & SECURITY GUARDS PASSED")
