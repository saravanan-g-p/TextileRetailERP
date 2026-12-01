-- =====================================================================
-- identity-service  ·  V3__authorization_server.sql
-- Tables used by the JDBC repositories of the OAuth2 authorization server
-- (Spring Security 7). Column names follow the schema shipped with the
-- authorization server, adapted to MySQL types (BLOB/TEXT, DATETIME).
-- MUST be re-checked against the exact schema file in the Spring Security
-- version pinned at scaffolding (Phase 4) before first use.
-- =====================================================================

CREATE TABLE oauth2_registered_client (
    id                            VARCHAR(100)  NOT NULL,
    client_id                     VARCHAR(100)  NOT NULL,
    client_id_issued_at           TIMESTAMP     NOT NULL DEFAULT CURRENT_TIMESTAMP,
    client_secret                 VARCHAR(200)  NULL COMMENT 'Encoded; raw secret only in external config',
    client_secret_expires_at      TIMESTAMP     NULL,
    client_name                   VARCHAR(200)  NOT NULL,
    client_authentication_methods VARCHAR(1000) NOT NULL,
    authorization_grant_types     VARCHAR(1000) NOT NULL,
    redirect_uris                 VARCHAR(1000) NULL,
    post_logout_redirect_uris     VARCHAR(1000) NULL,
    scopes                        VARCHAR(1000) NOT NULL,
    client_settings               VARCHAR(2000) NOT NULL,
    token_settings                VARCHAR(2000) NOT NULL,
    PRIMARY KEY (id),
    CONSTRAINT uk_oauth2_registered_client_client_id UNIQUE (client_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE oauth2_authorization (
    id                            VARCHAR(100)  NOT NULL,
    registered_client_id          VARCHAR(100)  NOT NULL,
    principal_name                VARCHAR(200)  NOT NULL,
    authorization_grant_type      VARCHAR(100)  NOT NULL,
    authorized_scopes             VARCHAR(1000) NULL,
    attributes                    BLOB          NULL,
    state                         VARCHAR(500)  NULL,
    authorization_code_value      BLOB          NULL,
    authorization_code_issued_at  TIMESTAMP     NULL,
    authorization_code_expires_at TIMESTAMP     NULL,
    authorization_code_metadata   BLOB          NULL,
    access_token_value            BLOB          NULL,
    access_token_issued_at        TIMESTAMP     NULL,
    access_token_expires_at       TIMESTAMP     NULL,
    access_token_metadata         BLOB          NULL,
    access_token_type             VARCHAR(100)  NULL,
    access_token_scopes           VARCHAR(1000) NULL,
    oidc_id_token_value           BLOB          NULL,
    oidc_id_token_issued_at       TIMESTAMP     NULL,
    oidc_id_token_expires_at      TIMESTAMP     NULL,
    oidc_id_token_metadata        BLOB          NULL,
    refresh_token_value           BLOB          NULL,
    refresh_token_issued_at       TIMESTAMP     NULL,
    refresh_token_expires_at      TIMESTAMP     NULL,
    refresh_token_metadata        BLOB          NULL,
    user_code_value               BLOB          NULL,
    user_code_issued_at           TIMESTAMP     NULL,
    user_code_expires_at          TIMESTAMP     NULL,
    user_code_metadata            BLOB          NULL,
    device_code_value             BLOB          NULL,
    device_code_issued_at         TIMESTAMP     NULL,
    device_code_expires_at        TIMESTAMP     NULL,
    device_code_metadata          BLOB          NULL,
    PRIMARY KEY (id),
    INDEX ix_oauth2_authorization_principal (principal_name),
    INDEX ix_oauth2_authorization_refresh_exp (refresh_token_expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE oauth2_authorization_consent (
    registered_client_id VARCHAR(100)  NOT NULL,
    principal_name       VARCHAR(200)  NOT NULL,
    authorities          VARCHAR(1000) NOT NULL,
    PRIMARY KEY (registered_client_id, principal_name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
