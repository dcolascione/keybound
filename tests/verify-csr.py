import sys
from pathlib import Path
from cryptography import x509
from cryptography.hazmat.primitives import serialization
from cryptography.x509.oid import NameOID
root = Path(sys.argv[1])
rich = x509.load_pem_x509_csr((root / "rich.csr").read_bytes())
plain = x509.load_pem_x509_csr((root / "updated-username.csr").read_bytes())
assert rich.is_signature_valid and plain.is_signature_valid
expected = [(NameOID.COUNTRY_NAME,"US"),(NameOID.STATE_OR_PROVINCE_NAME,"Example State"),(NameOID.LOCALITY_NAME,"Example City"),(NameOID.ORGANIZATION_NAME,"Example, CN=literal + ☃"),(NameOID.ORGANIZATIONAL_UNIT_NAME,"Example Test Device"),(NameOID.COMMON_NAME,"alice")]
assert [(a.oid,a.value) for a in rich.subject] == expected
san = rich.extensions.get_extension_for_class(x509.SubjectAlternativeName)
assert not san.critical
assert san.value.get_values_for_type(x509.DNSName) == ["test-device.home.example","other.home.example"]
assert san.value.get_values_for_type(x509.RFC822Name) == ["alice@example.com"]
assert len(rich.extensions) == 1 and len(plain.extensions) == 0
public = lambda csr: csr.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)
assert public(rich) == public(plain) == (root / "public.der").read_bytes()
print("Passed independent CSR signature, exact subject, SAN encoding, and same-key checks")
