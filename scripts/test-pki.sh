#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
fixture_dir=$(mktemp -d)
trap 'rm -rf "$fixture_dir"' EXIT
javac -d "$fixture_dir/classes" app/src/main/java/dev/keybound/app/{Pki,CsrSubject,CertificateStructure}.java tests/PkiHarness.java tests/SelfSignedHarness.java tests/CertificateStructureHarness.java
java -cp "$fixture_dir/classes" dev.keybound.app.CertificateStructureHarness
java -cp "$fixture_dir/classes" dev.keybound.app.PkiHarness csr "$fixture_dir"
for profile in rsa rsa-3072 ed25519 p384; do
    openssl req -in "$fixture_dir/$profile.csr" -verify -noout
done
openssl req -in "$fixture_dir/rsa.csr" -pubkey -noout | openssl pkey -pubin -outform DER > "$fixture_dir/rsa-verified.der"
cmp "$fixture_dir/rsa-public.der" "$fixture_dir/rsa-verified.der"
openssl req -in "$fixture_dir/rich.csr" -verify -noout
python3 tests/verify-csr.py "$fixture_dir"
for profile in only-eku only-ku neither explicit multi non-client; do
    openssl req -in "$fixture_dir/$profile.csr" -verify -noout -text > "$fixture_dir/$profile.txt"
done
grep -q 'TLS Web Client Authentication' "$fixture_dir/only-eku.txt"
grep -q 'DNS:device.example' "$fixture_dir/only-eku.txt"
if grep -q 'X509v3 Key Usage:' "$fixture_dir/only-eku.txt"; then exit 1; fi
grep -q 'X509v3 Key Usage: critical' "$fixture_dir/only-ku.txt"
grep -q 'Digital Signature' "$fixture_dir/only-ku.txt"
if grep -q 'X509v3 Extended Key Usage:' "$fixture_dir/only-ku.txt"; then exit 1; fi
if grep -Eq 'X509v3 (Extended )?Key Usage:' "$fixture_dir/neither.txt"; then exit 1; fi
grep -q 'Digital Signature' "$fixture_dir/explicit.txt"
grep -q 'TLS Web Client Authentication' "$fixture_dir/explicit.txt"
grep -q 'Digital Signature, Non Repudiation, Key Encipherment, Key Agreement, CRL Sign, Decipher Only' "$fixture_dir/multi.txt"
grep -q 'TLS Web Server Authentication' "$fixture_dir/multi.txt"
grep -q 'Code Signing' "$fixture_dir/multi.txt"
grep -q 'E-mail Protection' "$fixture_dir/multi.txt"
grep -q 'Certificate Sign, CRL Sign' "$fixture_dir/non-client.txt"
grep -q 'TLS Web Server Authentication' "$fixture_dir/non-client.txt"
if grep -q 'TLS Web Client Authentication' "$fixture_dir/non-client.txt"; then exit 1; fi
openssl req -in "$fixture_dir/phone.csr" -verify -noout
openssl req -in "$fixture_dir/phone.csr" -noout -subject -nameopt RFC2253
openssl req -in "$fixture_dir/updated-username.csr" -verify -noout
[[ $(openssl req -in "$fixture_dir/updated-username.csr" -noout -subject -nameopt RFC2253) == 'subject=CN=dan@example.com' ]]
openssl req -in "$fixture_dir/phone.csr" -pubkey -noout > "$fixture_dir/first-public.pem"
openssl req -in "$fixture_dir/updated-username.csr" -pubkey -noout > "$fixture_dir/updated-public.pem"
cmp "$fixture_dir/first-public.pem" "$fixture_dir/updated-public.pem"
echo 'Passed CSR username update and same-public-key checks'

openssl req -x509 -newkey rsa:2048 -nodes -subj '/CN=Test CA' -days 2 -keyout "$fixture_dir/ca-key.pem" -out "$fixture_dir/ca.pem" >/dev/null 2>&1
openssl req -x509 -newkey rsa:2048 -nodes -subj '/CN=Other CA' -days 2 -keyout "$fixture_dir/other-key.pem" -out "$fixture_dir/other-ca.pem" >/dev/null 2>&1
cat > "$fixture_dir/client.ext" <<'EXT'
basicConstraints=critical,CA:false
keyUsage=critical,digitalSignature
extendedKeyUsage=clientAuth
EXT
openssl x509 -req -in "$fixture_dir/phone.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 1 -days 1 -extfile "$fixture_dir/client.ext" -out "$fixture_dir/leaf.pem" >/dev/null 2>&1
openssl x509 -req -in "$fixture_dir/rsa.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 6 -days 1 -extfile "$fixture_dir/client.ext" -out "$fixture_dir/rsa-leaf.pem"
openssl verify -purpose sslclient -CAfile "$fixture_dir/ca.pem" "$fixture_dir/rsa-leaf.pem"
openssl req -in "$fixture_dir/dedicated-rsa.csr" -verify -noout
openssl req -in "$fixture_dir/dedicated-rsa.csr" -noout -text > "$fixture_dir/dedicated-rsa.txt"
grep -q 'DNS:device.example' "$fixture_dir/dedicated-rsa.txt"
openssl x509 -req -copy_extensions copy -in "$fixture_dir/dedicated-rsa.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 7 -days 1 -out "$fixture_dir/dedicated-rsa.pem"
sed 's/digitalSignature/digitalSignature,keyEncipherment/' "$fixture_dir/client.ext" > "$fixture_dir/rsa-encipherment.ext"
sed '/^keyUsage=/d' "$fixture_dir/client.ext" > "$fixture_dir/rsa-no-ku.ext"
sed 's/clientAuth/clientAuth,serverAuth/' "$fixture_dir/client.ext" > "$fixture_dir/rsa-mixed-eku.ext"
sed '/^keyUsage=/d; /^extendedKeyUsage=/d' "$fixture_dir/client.ext" > "$fixture_dir/rsa-no-usage.ext"
for fixture in rsa-encipherment rsa-no-ku rsa-mixed-eku rsa-no-usage; do
    openssl x509 -req -in "$fixture_dir/rsa.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -days 1 -extfile "$fixture_dir/$fixture.ext" -out "$fixture_dir/$fixture.pem"
done
sed 's/clientAuth/serverAuth/'  "$fixture_dir/client.ext" > "$fixture_dir/server.ext"
openssl x509 -req -in "$fixture_dir/phone.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 2 -days 1 -extfile "$fixture_dir/server.ext" -out "$fixture_dir/server-only.pem" >/dev/null 2>&1
sed 's/digitalSignature/keyAgreement/' "$fixture_dir/client.ext" > "$fixture_dir/usage.ext"
openssl x509 -req -in "$fixture_dir/phone.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 3 -days 1 -extfile "$fixture_dir/usage.ext" -out "$fixture_dir/wrong-usage.pem" >/dev/null 2>&1
openssl x509 -in "$fixture_dir/leaf.pem" -outform DER -out "$fixture_dir/leaf.der"
openssl crl2pkcs7 -nocrl -certfile "$fixture_dir/leaf.pem" -certfile "$fixture_dir/ca.pem" -outform DER -out "$fixture_dir/chain.p7b"
openssl crl2pkcs7 -nocrl -certfile "$fixture_dir/leaf.pem" -certfile "$fixture_dir/ca.pem" -outform PEM -out "$fixture_dir/chain-pem.p7b"
cp "$fixture_dir/client.ext" "$fixture_dir/attestation.ext"
# Synthetic parser fixture only; not an actual trusted Android attestation.
echo '1.3.6.1.4.1.11129.2.1.17=DER:30:17:02:01:03:0A:01:02:02:01:04:0A:01:02:04:03:01:02:03:04:00:30:00:30:00' >> "$fixture_dir/attestation.ext"
openssl x509 -req -in "$fixture_dir/phone.csr" -CA "$fixture_dir/ca.pem" -CAkey "$fixture_dir/ca-key.pem" -set_serial 4 -days 1 -extfile "$fixture_dir/attestation.ext" -out "$fixture_dir/attested.pem" >/dev/null 2>&1
# openssl ca supports backdating on OpenSSL 3.0 as well as newer versions.
touch "$fixture_dir/ca-index.txt"
printf '05\n' > "$fixture_dir/ca-serial"
cat > "$fixture_dir/expired-ca.cnf" <<EOF
[ca]
default_ca = fixture_ca
[fixture_ca]
database = $fixture_dir/ca-index.txt
serial = $fixture_dir/ca-serial
new_certs_dir = $fixture_dir
policy = names
[names]
commonName = supplied
EOF
{ printf '[client]\n'; cat "$fixture_dir/client.ext"; } > "$fixture_dir/expired.ext"
openssl ca -batch -config "$fixture_dir/expired-ca.cnf" -cert "$fixture_dir/ca.pem" \
    -keyfile "$fixture_dir/ca-key.pem" -md sha256 -in "$fixture_dir/phone.csr" \
    -startdate 20000101000000Z -enddate 20000102000000Z \
    -extfile "$fixture_dir/expired.ext" -extensions client -preserveDN -notext -out "$fixture_dir/expired.pem" >/dev/null 2>&1
java -cp "$fixture_dir/classes" dev.keybound.app.PkiHarness validate "$fixture_dir"
java -cp "$fixture_dir/classes" dev.keybound.app.SelfSignedHarness "$fixture_dir"
for cert in "$fixture_dir"/self-*.pem; do
    openssl verify -check_ss_sig -purpose sslclient -CAfile "$cert" "$cert"
    if openssl verify -purpose sslserver -CAfile "$cert" "$cert" 2>/dev/null; then
        echo "Self-signed client certificate unexpectedly valid for server use: $cert" >&2
        exit 1
    fi
done
