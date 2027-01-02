#!/bin/bash

set -eo pipefail

DIR=app/src/main/assets/sing-box
rm -rf $DIR
mkdir -p $DIR
cd $DIR

# Geo databases are pinned to exact releases with SHA-256 verification so
# builds are reproducible. Bump deliberately: update version + checksum
# together (checksums are published as <file>.sha256sum release assets).

####
VERSION_GEOIP=20261212
SHA256_GEOIP=093703c41bc539eefa0d6f70c20219166739608001716cc3ce746396e2ac63ed
echo VERSION_GEOIP=$VERSION_GEOIP
echo -n $VERSION_GEOIP > geoip.version.txt
curl -fLSsO https://github.com/SagerNet/sing-geoip/releases/download/$VERSION_GEOIP/geoip.db
echo "$SHA256_GEOIP  geoip.db" | sha256sum -c -
xz -9 geoip.db

####
VERSION_GEOSITE=20270102015221
SHA256_GEOSITE=779d93188bd92708f7c73f612b6cee83eaa67bc9b2fd4dcc9efbe23e14fd6b9a
echo VERSION_GEOSITE=$VERSION_GEOSITE
echo -n $VERSION_GEOSITE > geosite.version.txt
curl -fLSsO https://github.com/SagerNet/sing-geosite/releases/download/$VERSION_GEOSITE/geosite.db
echo "$SHA256_GEOSITE  geosite.db" | sha256sum -c -
xz -9 geosite.db
