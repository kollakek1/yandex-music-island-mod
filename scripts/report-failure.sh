#!/usr/bin/env bash
# Best-effort failure reporter for .github/workflows/check-rustore.yml.
#
# Opens a GitHub issue labelled "autopatch-failure" for the failed version, or
# comments on an already open issue for the same version. The script always
# exits 0: a problem in reporting must not hide the original workflow failure.
#
# Expected environment (all optional except GH_TOKEN/GH_REPO via workflow):
#   GH_TOKEN, GH_REPO, VERSION_CODE, VERSION_NAME, RELEASE_TAG, DOWNLOAD_URL,
#   RUN_URL, EVENT_NAME, FORCE_REBUILD, REF_NAME, COMMIT_SHA, ACTOR,
#   LOG_DIR (default: ci-logs), ARTIFACT_NAME (default: check-rustore-logs),
#   GITHUB_SERVER_URL (default: https://github.com)

set -uo pipefail

warn() { printf '::warning::%s\n' "$*" >&2; }
info() { printf '%s\n' "$*"; }

if ! command -v gh >/dev/null 2>&1; then
  warn "gh CLI не найден — issue о сбое не создан."
  exit 0
fi

server_url="${GITHUB_SERVER_URL:-https://github.com}"
repository="${GH_REPO:-${GITHUB_REPOSITORY:-}}"
run_id="${RUN_ID:-${GITHUB_RUN_ID:-}}"
run_url="${RUN_URL:-}"
artifact_name="${ARTIFACT_NAME:-check-rustore-logs}"
log_dir="${LOG_DIR:-ci-logs}"

version_code="${VERSION_CODE:-}"
version_name="${VERSION_NAME:-}"
release_tag="${RELEASE_TAG:-}"
download_url="${DOWNLOAD_URL:-}"
event_name="${EVENT_NAME:-}"
force_rebuild="${FORCE_REBUILD:-false}"
ref_name="${REF_NAME:-}"
commit_sha="${COMMIT_SHA:-}"
actor="${ACTOR:-}"

if [[ ! "$version_code" =~ ^[0-9]+$ ]]; then
  version_code=""
fi

# Keep metadata single-line so it cannot break the Markdown body.
version_name="${version_name//$'\r'/}"
version_name="${version_name//$'\n'/ }"
release_tag="${release_tag//$'\r'/}"
release_tag="${release_tag//$'\n'/ }"

if [[ -z "$repository" ]]; then
  warn "GH_REPO/GITHUB_REPOSITORY не задан — issue о сбое не создан."
  exit 0
fi

if [[ -z "$run_url" ]]; then
  if [[ -n "$run_id" ]]; then
    run_url="${server_url}/${repository}/actions/runs/${run_id}"
  else
    run_url="${server_url}/${repository}/actions"
  fi
fi

docs_ref="${commit_sha:-main}"
docs_url="${server_url}/${repository}/blob/${docs_ref}/docs/CI.md"

if [[ -n "$version_code" ]]; then
  title="Автосборка не удалась: Яндекс Музыка ${version_name:-?} (${version_code})"
  jq_filter=".[] | select((.title | startswith(\"Автосборка не удалась\")) and (.title | contains(\"(${version_code})\"))) | .number"
else
  title="Автосборка не удалась: проверка RuStore"
  jq_filter='.[] | select((.title | startswith("Автосборка не удалась")) and (.title | contains("проверка RuStore"))) | .number'
fi

# Pick the most relevant log: the newest per-variant build log first (the failing variant
# is built last), then check/other steps.
log_file=""
if compgen -G "${log_dir}/build-*.log" >/dev/null 2>&1; then
  log_file="$(ls -1t "${log_dir}"/build-*.log 2>/dev/null | head -n 1 || true)"
fi
if [[ -z "$log_file" || ! -s "$log_file" ]]; then
  log_file=""
  for candidate in \
    "${log_dir}/build.log" \
    "${log_dir}/check.log" \
    "${log_dir}/meta.log" \
    "${log_dir}/checksums.log" \
    "${log_dir}/notes.log" \
    "${log_dir}/publish.log" \
    "${log_dir}/version.log"; do
    if [[ -s "$candidate" ]]; then
      log_file="$candidate"
      break
    fi
  done
fi

log_tail="Лог не найден (артефакт ${artifact_name} может быть пустым)."
if [[ -n "$log_file" ]]; then
  log_tail="$(tail -n 80 "$log_file" 2>/dev/null | tail -c 12000 || true)"
  if [[ -z "$log_tail" ]]; then
    log_tail="Лог ${log_file} пуст."
  fi
fi

build_body() {
  local kind="${1:-new}"

  if [[ "$kind" == "comment" ]]; then
    printf '%s\n\n' '## Повторный сбой той же версии'
  else
    printf '%s\n\n' '## Сбой автосборки'
  fi

  printf 'Workflow run: %s\n\n' "$run_url"
  printf '%s\n' "- Событие: \`${event_name:-?}\`; force: \`${force_rebuild}\`; ref: \`${ref_name:-?}\`; коммит: \`${commit_sha:-?}\`; инициатор: \`${actor:-?}\`"

  if [[ -n "$version_code" || -n "$version_name" || -n "$release_tag" ]]; then
    printf '%s\n' "- Версия Яндекс Музыки: \`${version_name:-?}\` (versionCode \`${version_code:-?}\`)"
    printf '%s\n' "- Релизный тег: \`${release_tag:-?}\`"
  else
    printf '%s\n' '- Версия ещё не определена (сбой до завершения проверки RuStore).'
  fi
  if [[ -n "$download_url" ]]; then
    printf '%s\n' "- Ссылка на APK RuStore: \`${download_url}\`"
  fi

  printf '\n%s\n\n' '### Последние строки лога'
  printf 'Источник: `%s`. Полный лог — в артефакте `%s` этого запуска.\n\n' "${log_file:-лог не найден}" "$artifact_name"
  printf '%s\n' '`````text'
  printf '%s\n' "$log_tail"
  printf '%s\n\n' '`````'

  printf '%s\n\n' '### Что делать'
  printf '1. Откройте [запуск workflow](%s) и скачайте артефакт `%s`.\n' "$run_url" "$artifact_name"
  printf '2. Найдите причину в шаге, который завершился ошибкой; типовые случаи описаны в [docs/CI.md](%s).\n' "$docs_url"
  printf '%s\n' '3. Исправьте проблему и перезапустите workflow. Если версия уже определена, используйте `force=true`, чтобы пересобрать и переопубликовать релиз.'
}

# Look for an already open failure issue for the same version (labelled or not,
# so even an unlabelled fallback issue is not duplicated). Restricting by the
# title prefix avoids matching unrelated issues that mention a versionCode.
existing_number="$(gh issue list \
  --repo "$repository" \
  --state open \
  --limit 100 \
  --json number,title \
  --jq "$jq_filter" 2>/dev/null | head -n 1 || true)"
existing_number="${existing_number//$'\r'/}"
existing_number="${existing_number//$'\n'/}"
if [[ ! "$existing_number" =~ ^[0-9]+$ ]]; then
  existing_number=""
fi

body_file="$(mktemp "${TMPDIR:-/tmp}/autopatch-failure.XXXXXX")" || {
  warn "Не удалось создать временный файл для issue о сбое."
  exit 0
}
trap 'rm -f "$body_file"' EXIT

if [[ -n "$existing_number" ]]; then
  build_body comment > "$body_file"
  if gh issue comment "$existing_number" --repo "$repository" --body-file "$body_file" >/dev/null 2>&1; then
    info "Обновлён открытый issue #${existing_number} (autopatch-failure)."
  else
    warn "Не удалось прокомментировать issue #${existing_number}; сбой не отражён в issue."
  fi
  exit 0
fi

build_body new > "$body_file"

# The label may not exist in a fresh repository; creation is idempotent here
# because an existing label simply makes this command fail and is ignored.
gh label create autopatch-failure \
  --repo "$repository" \
  --color "D93F0B" \
  --description "Сбой автоматической сборки и релиза check-rustore" >/dev/null 2>&1 || true

if issue_url="$(gh issue create --repo "$repository" --title "$title" --label autopatch-failure --body-file "$body_file" 2>/dev/null)"; then
  info "Создан issue: ${issue_url}"
  exit 0
fi

# Fallback if the label could not be created for some reason.
if issue_url="$(gh issue create --repo "$repository" --title "$title" --body-file "$body_file" 2>/dev/null)"; then
  warn "Issue создан без метки autopatch-failure (метку создать не удалось): ${issue_url}"
  exit 0
fi

warn "Не удалось создать issue о сбое. Проверьте права issues: write у GITHUB_TOKEN и доступность GitHub API."
exit 0
