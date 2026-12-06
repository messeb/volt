#!/usr/bin/env bash
# Runs the README quick start the way a newcomer would, checks that it works,
# and times it:
#
#   1. The Java block in README.md's "Quick start" must match
#      examples/QuickStart.java, so the README never shows untested code.
#   2. Build Volt from source (mvn compile).
#   3. Launch examples/QuickStart.java with the JDK source launcher, exactly as
#      the README says, and wait for the first authenticated 200.
#   4. Check the documented responses: public /health, 401 without a key or
#      with a wrong key, and the JSON greeting with the key.
#   5. Compile every file in examples/, outside the timed path.
#
# Run from anywhere: scripts/quickstart-check.sh
# Needs: JDK 21+, Maven, curl. Optional environment: PORT (default 18080),
# START_TIMEOUT in seconds (default 60). On GitHub Actions the timings are also
# written to the job summary.
set -euo pipefail

cd "$(dirname "$0")/.."

PORT="${PORT:-18080}"
START_TIMEOUT="${START_TIMEOUT:-60}"
API_KEY="quickstart-check-key"
EXAMPLE="examples/QuickStart.java"

work="$(mktemp -d)"
server_pid=""

cleanup() {
    if [[ -n "$server_pid" ]] && kill -0 "$server_pid" 2>/dev/null; then
        kill "$server_pid" 2>/dev/null || true
        wait "$server_pid" 2>/dev/null || true
    fi
    rm -rf "$work"
}
trap cleanup EXIT

fail() {
    echo "quickstart-check: FAIL: $*" >&2
    if [[ -s "$work/server.log" ]]; then
        echo "--- server output ---" >&2
        grep -v '^Picked up ' "$work/server.log" >&2 || true
    fi
    exit 1
}

# Milliseconds since the epoch. EPOCHREALTIME needs bash 5; older shells
# (macOS ships bash 3.2) fall back to whole seconds.
now_ms() {
    if [[ -n "${EPOCHREALTIME:-}" ]]; then
        local t="${EPOCHREALTIME/[.,]/}"
        echo "${t:0:${#t}-3}"
    else
        echo "$(($(date +%s) * 1000))"
    fi
}

for tool in java javac mvn curl; do
    command -v "$tool" >/dev/null 2>&1 || fail "$tool is not on the PATH"
done

# 1. README block and example file must be identical.
awk '
    /<!-- quickstart:example:start -->/ { inside = 1; next }
    /<!-- quickstart:example:end -->/   { inside = 0 }
    inside && !/^```/                   { print }
' README.md > "$work/readme-example.java"
[[ -s "$work/readme-example.java" ]] \
    || fail "README.md has no quickstart:example markers around the quick start"
if ! diff -u "$EXAMPLE" "$work/readme-example.java" > "$work/readme.diff"; then
    cat "$work/readme.diff" >&2
    fail "the README quick start differs from $EXAMPLE; update one to match the other"
fi
echo "README quick start matches $EXAMPLE"

# 2. Build Volt from source, as the README does.
started_ms="$(now_ms)"
mvn --batch-mode --no-transfer-progress --quiet compile \
    || fail "mvn compile failed"
built_ms="$(now_ms)"
echo "built Volt"

# 3. Launch the quick start as documented and wait for the first
#    authenticated 200.
launched_ms="$(now_ms)"
API_KEY="$API_KEY" PORT="$PORT" \
    java -cp target/classes "$EXAMPLE" > "$work/server.log" 2>&1 &
server_pid=$!

base="http://127.0.0.1:$PORT"
deadline=$((launched_ms + START_TIMEOUT * 1000))
status=""
while :; do
    kill -0 "$server_pid" 2>/dev/null || fail "the quick start exited before serving"
    status="$(curl --silent --output "$work/body" --write-out '%{http_code}' \
        --max-time 2 --header "X-Api-Key: $API_KEY" "$base/hello/Ada" || true)"
    [[ "$status" == "200" ]] && break
    (( $(now_ms) < deadline )) \
        || fail "no authenticated 200 within ${START_TIMEOUT}s (last status: ${status:-none})"
    sleep 0.05
done
first_200_ms="$(now_ms)"

# 4. The documented behaviour.
expect() {
    local description="$1" want_status="$2" want_body="$3"
    shift 3
    local got_status got_body
    got_status="$(curl --silent --output "$work/body" --write-out '%{http_code}' \
        --max-time 5 "$@")" || fail "$description: request failed"
    got_body="$(cat "$work/body")"
    [[ "$got_status" == "$want_status" ]] \
        || fail "$description: expected status $want_status, got $got_status ($got_body)"
    if [[ -n "$want_body" && "$got_body" != "$want_body" ]]; then
        fail "$description: expected body $want_body, got $got_body"
    fi
    echo "ok: $description -> $got_status"
}

expect "authenticated greeting" 200 '{"message":"Hello, Ada"}' \
    --header "X-Api-Key: $API_KEY" "$base/hello/Ada"
expect "public health check" 200 'ok' "$base/health"
expect "greeting without a key" 401 '' "$base/hello/Ada"
expect "greeting with a wrong key" 401 '' --header "X-Api-Key: wrong" "$base/hello/Ada"

# 5. Compile every other example too, outside the timed path, so none of them
#    can rot unnoticed.
javac -d "$work/examples" -cp target/classes examples/*.java \
    || fail "an example in examples/ does not compile"
echo "ok: examples/*.java compile"

build_ms=$((built_ms - started_ms))
serve_ms=$((first_200_ms - launched_ms))
total_ms=$((first_200_ms - started_ms))

java_version="$(java -version 2>&1 | grep -v '^Picked up ' | head -n 1)"
echo
echo "quickstart-check: PASS"
echo "  build (mvn compile):               ${build_ms} ms"
echo "  launch to first authenticated 200: ${serve_ms} ms"
echo "  total, build to first 200:         ${total_ms} ms"
echo "  java: $java_version"

if [[ -n "${GITHUB_STEP_SUMMARY:-}" ]]; then
    {
        echo "### Quick start: time to first authenticated 200"
        echo
        echo "| Step | Time |"
        echo "| --- | --- |"
        echo "| Build Volt (\`mvn compile\`) | ${build_ms} ms |"
        echo "| Launch \`$EXAMPLE\` to first authenticated 200 | ${serve_ms} ms |"
        echo "| **Total** | **${total_ms} ms** |"
        echo
        echo "Java: \`$java_version\`"
    } >> "$GITHUB_STEP_SUMMARY"
fi
