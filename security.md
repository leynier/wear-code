# Security Policy

Wear Code holds a session for your T3 Code server on your watch, so security reports are taken seriously.

## Reporting a vulnerability

Please **do not open a public issue**. Use [GitHub private vulnerability reporting](https://github.com/leynier/wear-code/security/advisories/new) with steps to reproduce and the impact you see. You should get a reply within a week.

Problems in T3 Code itself belong to its maintainers: see [T3 Code's security policy](https://github.com/pingdotgg/t3code/blob/main/SECURITY.md).

## How the app protects your session

- The watch redeems the pairing code itself; the phone companion only relays the link and never sees a token.
- Sessions use DPoP with a key generated in the Android Keystore; the session store is encrypted with a Keystore AES key and excluded from backups.
- The watch asks for the smallest scopes it needs and appears as its own client in T3 Code's Sharing & access, where you can revoke it.
- A session paired over HTTPS is never sent over plain HTTP, and every alternative route is checked against the server's environment ID before credentials are sent.

## Supported versions

Only the latest commit on `main` is supported.
