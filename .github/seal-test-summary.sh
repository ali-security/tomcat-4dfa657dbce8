#!/usr/bin/env bash
# Print a per-test skip report and pass/fail totals from Tomcat's plain-text
# JUnit reports (output/build/logs/TEST-*.txt). Tomcat's junit runner prints no
# overall total and its tests skip via bare JUnit assumptions, so this states
# the cause of each known bare assumption next to the skipped test.
set -uo pipefail
cd output/build/logs 2>/dev/null || { echo "No test logs directory"; exit 0; }
ls TEST-*.txt > /dev/null 2>&1 || { echo "No test report files"; exit 0; }
JAVA_DESC="$(java -version 2>&1 | head -1)"
awk -v jdk="$JAVA_DESC" '
  function cause(suite, test, r) {
    if (suite ~ /^org\.apache\.el\.parser\.TestAstIdentifier\./)
      return "assumeFalse(JreCompat.isJre9Available()): Java 8-only identifier-table test, job runs " jdk
    if (test ~ /\[OpenSSL/ && r ~ /got: <false>, expected: is <true>/)
      return "OpenSSL/tcnative variant: TesterSupport assumeTrue(isAprAvailable()) false, no test.apr.loc in upstream smoke job (JSSE only); runs in Full_Tests legs"
    return r
  }
  FNR == 1 { suite = FILENAME; sub(/^TEST-/, "", suite); sub(/\.txt$/, "", suite); nsuites++; last = "" }
  /^Tests run: / { l = $0; gsub(",", "", l); split(l, a, " "); t += a[3]; f += a[5]; e += a[7]; s += a[9] }
  /^Testcase: / { tc++; last = $2 }
  /^\tSKIPPED/ { r = $0; sub(/^\tSKIPPED:? ?/, "", r); if (r == "") r = "(no message)"; r = cause(suite, last, r); printf "SKIPPED %s :: %s -- reason: %s\n", suite, last, r; grp[suite " -- " r]++ }
  /^\tFAILED/ { printf "FAILED %s :: %s\n", suite, last }
  /^\tCaused an ERROR/ { printf "ERROR %s :: %s\n", suite, last }
  END {
    for (k in grp) printf "SKIP-GROUP %d x %s\n", grp[k], k
    printf "TOTALS: suites=%d tests=%d passed=%d failures=%d errors=%d skipped=%d (testcase lines=%d)\n", nsuites, t, t - f - e - s, f, e, s, tc
  }
' TEST-*.txt
for fn in TEST-*.txt; do grep -aq "^Tests run: " "$fn" || echo "NOTE: $fn has no Tests run header; its testcases are counted in testcase lines above"; done
