#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
umask 077
mkdir -p logs
if [[ ! -f server.p12 ]]; then
  keytool -genkeypair -alias server -keyalg RSA -keysize 2048 -validity 30 -dname CN=localhost -ext SAN=dns:localhost -storetype PKCS12 -keystore server.p12 -storepass benchpass >/dev/null 2>&1
  keytool -exportcert -alias server -keystore server.p12 -storepass benchpass -file server.cer >/dev/null 2>&1
  keytool -importcert -noprompt -alias server -file server.cer -keystore trust.p12 -storetype PKCS12 -storepass benchpass >/dev/null 2>&1
fi
javac TlsBench.java ../TlsPlaintextFormatter.java -d .
common=(-Xms256m -Xmx256m -XX:+UseG1GC)
java "${common[@]}" -Djdk.tls.server.enableSessionTicketExtension=false -Djavax.net.ssl.keyStore=server.p12 -Djavax.net.ssl.keyStorePassword=benchpass TlsBench server >server.log 2>&1 &
server=$!
trap 'kill "$server" 2>/dev/null || true' EXIT
for i in {1..100}; do if grep -q READY server.log; then break; fi; sleep .1; done
grep -q READY server.log
echo 'mode,scenario,run,n,rps,cpu_us_per_req,thread_alloc_B_per_req,p50_us,p95_us,p99_us,gc_count,gc_ms' >results-ab-long.csv
for spec in A:1 B:1 B:2 A:2 A:3 B:3; do
  mode=${spec%:*}; run=${spec#*:}
  echo "Running $mode $run"
  opts=()
  if [[ $mode != A ]]; then
    level=OFF; [[ $mode == C ]] && level=ALL
    sed -e "s/^javax.net.ssl.level=.*/javax.net.ssl.level=$level/" -e "s|^java.util.logging.FileHandler.pattern=.*|java.util.logging.FileHandler.pattern=logs/$mode-$run-%g.log|" ../logging-plaintext.properties > "$mode-$run.properties"
    opts=(-Djavax.net.debug= "-Djava.util.logging.config.file=$mode-$run.properties")
  fi
  java "${common[@]}" "${opts[@]}" -Dbench.persistent.warmup=20000 -Dbench.persistent.count=40000 -Dbench.connection.warmup=250 -Dbench.connection.count=500 -Djavax.net.ssl.trustStore=trust.p12 -Djavax.net.ssl.trustStorePassword=benchpass TlsBench "$mode" "$run" | tee -a results-ab-long.csv
done
echo DONE
