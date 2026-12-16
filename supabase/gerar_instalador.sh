#!/usr/bin/env bash
# Junta todas as migrations em supabase/INSTALAR_BANCO.sql (arquivo único para colar no SQL Editor).
set -euo pipefail
cd "$(dirname "$0")"
out=INSTALAR_BANCO.sql
{
  head -7 "$out" 2>/dev/null || true
  for f in migrations/*.sql; do
    printf '\n-- >>>>> %s\n' "$(basename "$f")"
    cat "$f"
  done
} > "$out.tmp"
mv "$out.tmp" "$out"
echo "Gerado $out"
