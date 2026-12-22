#!/usr/bin/env bash
set -euo pipefail
umask 077
repo=izzyanfenester-collab/SG-Delivery-Planner
file=${1:?Supply a private PKCS12 path outside the checkout}
gh secret list --repo "$repo" > /dev/null
existing=$(gh secret list --repo "$repo")
if grep -q 'SG911_TEST_' <<< "$existing"; then echo 'Existing configuration found. Stopping.'; exit 1; fi
read -rsp 'Keystore password (store separately): ' PASS
echo
export PASS
trap 'unset PASS' EXIT
if [[ ! -e "$file" ]]; then
  read -rp 'Type NEW to create a new TESTING identity requiring migration: ' reply
  [[ "$reply" == NEW ]]
  keytool -genkeypair -keystore "$file" -storetype PKCS12 -storepass:env PASS -alias sgtesting -keyalg RSA -keysize 3072 -validity 12000 -dname 'CN=SG Delivery Testing'
fi
pin=$(keytool -exportcert -alias sgtesting -keystore "$file" -storepass:env PASS | openssl dgst -sha256 | awk '{print $NF}')
echo "Certificate SHA256 $pin"
printf %s "$pin" | gh secret set SG911_TEST_CERT_SHA256 --repo "$repo"
printf %s "$PASS" | gh secret set SG911_TEST_PASSWORD --repo "$repo"
openssl base64 -A -in "$file" | gh secret set SG911_TEST_STORE_B64 --repo "$repo"
