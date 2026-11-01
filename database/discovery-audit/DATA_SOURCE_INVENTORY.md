# Data source and persistence inventory

## Source inventory

| Source | Location | Active? | Persistence | Data |
|---|---|---:|---|---|
| JavaScript `data` object | `frontend/js/app.js:10-28` | Yes | In memory until saved | `goals`, `commitments`, `income`, `expenses`, `settings` |
| Demo plan LocalStorage | `app.js:5,40-52` | Yes | Browser persistent | Serialized plan |
| Personal plan LocalStorage | `app.js:6,51-52` | Yes | Browser persistent | Serialized plan |
| Frontend account LocalStorage | `app.js:7,54-57` | Yes | Browser persistent | Name, email, plaintext password |
| Session markers | `app.js:8,238-252` | Yes | Browser persistent | `"active"` and mode |
| Onboarding marker | `app.js:284,297` | Temporary | Browser persistent during onboarding | `"personal"` |
| PostgreSQL design | `database/schema.sql` | No | Planned only | Proposed relational model |
| API configuration | `app.js:5` | No | None | `http://localhost:8080/api` |
| Static HTML demo data | `frontend/index.html` | Display-only | None | Initial placeholder cards/tables |

No sessionStorage, IndexedDB, cookie, static JSON, mock HTTP response, or external API call was found.

## LocalStorage key detail

| Key | Write | Read | Delete | Stored shape / purpose |
|---|---|---|---|---|
| `life-simulator` | `saveData()` | `loadData()` and demo workspace | Reset/delete | JSON plan object for demo |
| `life-simulator-personal-data` | `saveData()` | personal workspace | Account-delete path | JSON plan object for personal mode |
| `life-simulator-personal-account` | `saveAccount()` | sign-in | Not removed by logout | `{name,email,password}`; frontend-only account |
| `life-simulator-demo-session` | `showWorkspace()` | initial boot | logout/delete | `"active"` session marker |
| `life-simulator-session-mode` | `showWorkspace()` | save, reset, boot, delete | logout/delete | `"demo"` or `"personal"` |
| `life-simulator-onboarding-mode` | `commitOnboarding()` | `saveData()` | end of onboarding | Temporary `"personal"` routing marker |

`JSON.stringify` is used for plans and accounts; `JSON.parse` is used on load. Invalid JSON falls back to defaults for plan data and `null` for the account. There is no schema version, migration, atomic write, quota handling, or cross-tab synchronization.

## Planned database source

`database/schema.sql` contains PostgreSQL syntax, `pgcrypto`, UUID defaults, foreign keys, checks, and indexes. It is not referenced by a build or migration tool and there is no JDBC, JPA, Spring Boot, PostgreSQL driver, or connection configuration in the project.

## Ownership and security

Demo and personal plans are separated only by browser keys and a mode marker. Any script with same-origin LocalStorage access can read or alter all values. The account password is stored in plaintext. The proposed backend must authenticate server-side, hash passwords, derive ownership from the authenticated principal, and never import this password value.
