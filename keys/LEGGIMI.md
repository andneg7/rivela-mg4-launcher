# Chiave di firma / Signing key

Nessuna chiave è nel repository. / No key is included in this repository.

La radio SWI68 accetta il launcher come app di sistema solo se è firmato con la **chiave di piattaforma** dell'unità.
Sulle unità provate è la chiave di prova pubblica di AOSP (`build/target/product/security/platform.pk8` e
`platform.x509.pem` nel codice di Android). Per farne un PKCS#12:

```
openssl pkcs8 -inform DER -nocrypt -in platform.pk8 -out platform.key.pem
openssl pkcs12 -export -in platform.x509.pem -inkey platform.key.pem -name platform -out platform.p12 -passout pass:android
KEYSTORE=$PWD/platform.p12 KEY_PASS=android KEY_ALIAS=platform ./build.sh
```

The SWI68 head unit accepts the launcher as a system app only when it is signed with the unit's **platform key**.
On the units tested this is the public AOSP test key. Changing the signing key prevents updating over an
installation signed with a different key.
