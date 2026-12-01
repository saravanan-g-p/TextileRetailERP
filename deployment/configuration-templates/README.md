# Configuration templates

Every service reads its secrets and site settings from files **outside** the application, in the folder named by the
`TRE_CONFIG_DIR` environment variable (default `C:\tre\config`):

```
C:\tre\config\
  application-common.yml        read by every service (Kafka, Eureka)
  <service>.yml                 one per service: database passwords, client secrets, keys
  keys\jwt-signing.p12          token signing keystore (scripts\windows\create-signing-key.ps1)
```

`scripts\windows\new-config.ps1` copies these templates there without overwriting existing files. Then replace every
`<...>` placeholder. Rules:

- Never commit the filled-in files. The repository's root `.gitignore` excludes `*.local.yml`, keystores (`*.p12`, `*.jks`, `*.pem`) and a top-level `config/` folder.
- Use a different password for each database user. The `*_migrator` users are used by Flyway at startup only.
- Restrict the folder to the Windows account that runs the services (`icacls C:\tre\config /inheritance:r /grant:r "<svc-account>:(OI)(CI)R" "Administrators:(OI)(CI)F"`).
- Any value here can instead be given as the environment variable named in each service's `application.yml`
  (for example `TRE_SALES_DB_APP_PASSWORD`); an environment variable wins over the file.

| File | Placeholders |
|---|---|
| application-common.yml | Eureka user and password, Kafka bootstrap servers |
| service-discovery.yml | Eureka password (same as above) |
| api-gateway.yml | gateway DB password, OAuth client secret (same value as in identity-service.yml) |
| identity-service.yml | DB passwords, OAuth client secret, keystore password, first administrator password |
| organization / catalog / inventory / sales | DB passwords |
| purchase-service.yml | DB passwords, bank-account encryption key (32 random bytes, Base64) |
