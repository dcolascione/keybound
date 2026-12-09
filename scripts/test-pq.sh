#!/usr/bin/env bash
# Desktop CSR and certificate interoperability only. Requires OpenSSL 3.5+.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${BCPROV_JAR:?Set BCPROV_JAR to a Bouncy Castle bcprov-jdk18on jar (tested with 1.81).}"
d=$(mktemp -d)
trap 'rm -rf "$d"' EXIT
javac -cp "$BCPROV_JAR" -d "$d/classes" app/src/main/java/dev/keybound/app/{Pki,CsrSubject}.java tests/PostQuantumHarness.java
cp="$d/classes:$BCPROV_JAR"
java -cp "$cp" dev.keybound.app.PostQuantumHarness "$d"
for variant in 44 65 87; do
    openssl req -in "$d/ML-DSA-$variant.csr" -verify -noout
done
openssl req -in "$d/pq.csr" -verify -noout
openssl req -in "$d/pq.csr" -pubkey -noout | openssl pkey -pubin -outform DER > "$d/openssl.spki"
cmp "$d/pq.spki" "$d/openssl.spki"
openssl req -x509 -newkey ec -pkeyopt ec_paramgen_curve:P-256 -noenc -subj /CN=Test-CA -days 2 -keyout "$d/ca-key.pem" -out "$d/ca.pem"
printf 'basicConstraints=critical,CA:false\nkeyUsage=critical,digitalSignature\nextendedKeyUsage=clientAuth\n' > "$d/client.ext"
openssl x509 -req -in "$d/pq.csr" -CA "$d/ca.pem" -CAkey "$d/ca-key.pem" -set_serial 1 -days 1 -extfile "$d/client.ext" -out "$d/leaf.pem"
openssl verify -purpose sslclient -CAfile "$d/ca.pem" "$d/leaf.pem"
cat "$d/leaf.pem" "$d/ca.pem" > "$d/pq-client.pem"
java -cp "$cp" dev.keybound.app.PostQuantumHarness "$d" verify
