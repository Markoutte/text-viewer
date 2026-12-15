# Bundled front-end assets

The Markdown preview loads these files from `app/src/main/assets/`. They are
vendored into the repository rather than fetched at build time, so their versions
and hashes are recorded here. Update this file whenever an asset is replaced.

| File | Version | Upstream | SHA-256 |
|---|---|---|---|
| `marked.min.js` | 12.0.2 | https://www.npmjs.com/package/marked/v/12.0.2 | `15fabce5b65898b32b03f5ed25e9f891a729ad4c0d6d877110a7744aa847a894` |
| `purify.min.js` | 3.4.8 | https://www.npmjs.com/package/dompurify/v/3.4.8 | `b656113abe5f9b5f2c30c8b10462b7b4e947e10a49f561058822bc48e9601b4a` |
| `mermaid.min.js` | 10.9.6 | https://www.npmjs.com/package/mermaid/v/10.9.6 | `eda3a0ad572bbe69a318c1be0163e8233dd824f3f12939e5168feba207767151` |

| `katex/katex.min.js`, `katex/katex.min.css`, `katex/fonts/*.woff2` | 0.16.11 | https://www.npmjs.com/package/katex/v/0.16.11 | `e6bfe5deebd4c7ccd272055bab63bd3ab2c73b907b6e6a22d352740a81381fd4` (js), `717bc9ae7853b61f0f76455dddf0ecd4f527a783f42de2ac24684899c1c46258` (css) |
| `hljs/highlight.min.js` | 11.10.0 | https://www.npmjs.com/package/highlight.js/v/11.10.0 | `471ef9ae90c407af440fcdc48edfeeb562106b3267bd12d99071c162fb52ed32` |
| `hljs/github.min.css` | 11.10.0 | same | `3a9a5def8b9c311e5ae43abde85c63133185eed4f0d9f67fea4b00a8308cf066` |
| `hljs/github-dark.min.css` | 11.10.0 | same | `9f208d022102b1d0c7aebfecd8e42ca7997d5de636649d2b31ea63093d809019` |
| `vis/vis-network.min.js` | 10.1.6 | https://github.com/visjs/vis-network | `ed8503c8922034696c86eff0068fac0535179c16bfc1796f7f724a3e8a90e665` |
| `viz/viz-global.js` | 3.31.0 (Graphviz) | https://github.com/mdaines/viz-js | `c9e0b310f9883910e01c66054b48b7ff4be3d8695141116635e72b0af152692e` |

The KaTeX and highlight.js files are copied from the markoutte/edit-split-preview
project; only the WOFF2 KaTeX fonts are bundled. The vis-network and Viz.js files are
copied from the markoutte/markdown-viewer project for the DOT graph preview. Their
licenses are in `licenses/`.

`preview.js`, `todo.js`, `dot.js`, `csv.js`, `hex.js` and `preview.css` are first-party and are not listed here.
