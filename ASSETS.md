# Bundled front-end assets

The Markdown preview loads these files from `app/src/main/assets/`. They are
vendored into the repository rather than fetched at build time, so their versions
and hashes are recorded here. Update this file whenever an asset is replaced.

| File | Version | Upstream | SHA-256 |
|---|---|---|---|
| `marked.min.js` | 4.3.0 | https://www.npmjs.com/package/marked/v/4.3.0 | `c68075672d976e4777390560baa112194855bd4404b13647da4855aae1f9360c` |
| `purify.min.js` | 3.4.8 | https://www.npmjs.com/package/dompurify/v/3.4.8 | `b656113abe5f9b5f2c30c8b10462b7b4e947e10a49f561058822bc48e9601b4a` |
| `mermaid.min.js` | 10.9.6 | https://www.npmjs.com/package/mermaid/v/10.9.6 | `eda3a0ad572bbe69a318c1be0163e8233dd824f3f12939e5168feba207767151` |

`preview.js` and `preview.css` are first-party and are not listed here.
