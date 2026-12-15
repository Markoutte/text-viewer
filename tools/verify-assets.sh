#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
sha256sum -c <<'SUMS'
15fabce5b65898b32b03f5ed25e9f891a729ad4c0d6d877110a7744aa847a894  app/src/main/assets/marked.min.js
b656113abe5f9b5f2c30c8b10462b7b4e947e10a49f561058822bc48e9601b4a  app/src/main/assets/purify.min.js
eda3a0ad572bbe69a318c1be0163e8233dd824f3f12939e5168feba207767151  app/src/main/assets/mermaid.min.js
e6bfe5deebd4c7ccd272055bab63bd3ab2c73b907b6e6a22d352740a81381fd4  app/src/main/assets/katex/katex.min.js
717bc9ae7853b61f0f76455dddf0ecd4f527a783f42de2ac24684899c1c46258  app/src/main/assets/katex/katex.min.css
471ef9ae90c407af440fcdc48edfeeb562106b3267bd12d99071c162fb52ed32  app/src/main/assets/hljs/highlight.min.js
3a9a5def8b9c311e5ae43abde85c63133185eed4f0d9f67fea4b00a8308cf066  app/src/main/assets/hljs/github.min.css
9f208d022102b1d0c7aebfecd8e42ca7997d5de636649d2b31ea63093d809019  app/src/main/assets/hljs/github-dark.min.css
ed8503c8922034696c86eff0068fac0535179c16bfc1796f7f724a3e8a90e665  app/src/main/assets/vis/vis-network.min.js
c9e0b310f9883910e01c66054b48b7ff4be3d8695141116635e72b0af152692e  app/src/main/assets/viz/viz-global.js
SUMS
