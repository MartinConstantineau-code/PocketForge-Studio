# Neurodivergent-Friendly UX & Calm Design System

ForgeLocal is intentionally crafted to welcome **beginners and neurodivergent creators**—including users with **ADHD, anxiety, sensory sensitivities, or executive-function fatigue**—without compromising deep technical capabilities for experienced builders.

---

## 1. Calm, Low-Arousal Color System

High-saturation neon colors and stark pure-black (`#000000`) / pure-white (`#FFFFFF`) contrasts cause visual vibration, eye strain, and heightened arousal. ForgeLocal uses muted, nature-inspired palettes:

### Daylight Calm (Default)
- **Canvas**: Warm Oat Linen (`#F5F3EE`) — eliminates harsh screen glare.
- **Cards**: Soft Cream Paper (`#FCFBF8`) with whisper-quiet stone borders (`#DDD9CF`).
- **Primary Accent**: Muted Eucalyptus Sage (`#467362`) — grounding, steady, reassuring.
- **Secondary Accent**: Soft Periwinkle Slate (`#5B6E99`) — calm cognitive separation for AI/RAG.
- **Tertiary Accent**: Warm Driftwood Clay (`#9E744E`) — gentle highlight for crypto & SQL actions.
- **Soft Status**: Never uses harsh flashing red; gentle rose-terracotta (`#B35C5C`) with supportive recovery guidance.

### Evening Calm (Dark Mode)
- **Canvas**: Deep Muted Pine-Slate (`#141B1E`) — avoids halation/blooming text.
- **Cards**: Soft Charcoal Slate (`#1C262B`) with subtle sage-slate dividers (`#2D3C42`).
- **Accents**: Mist Sage (`#86BCA6`), Soft Sky Slate (`#9BB0DB`), Warm Sand (`#D6B28D`).

---

## 2. Progressive Disclosure: Guided Mode vs. Technical Mode

A single top-bar toggle switches seamlessly between two modes at any moment:

| Dimension | **Guided Mode (Default)** | **Technical Mode (Pro)** |
|---|---|---|
| **Goal** | Reduce overwhelm, prevent choice paralysis, hide plumbing | Full engineering visibility and granular control |
| **Studio** | Friendly plain-English welcome, one-tap starter templates, visual blocks & live preview | Multi-model routing chips, Flutter/Dart code editor, local file tree, PQC build signatures |
| **Models & AI** | Simple "Active Brain" summary + plain-English "Ask Your Local Assistant" card | Full GGUF/LiteRT/ONNX registry, custom multi-step pipeline builder, LoRA hyperparameter lab |
| **Data & RAG** | Friendly "Saved Records" table cards & simple "Ask Your Notes" search | Full PostgreSQL / SQLite SQL console, `psql` commands, pgvector similarity scores |
| **Vault & Privacy** | Simple "Everything is Protected Offline" reassuring checklist & encrypted notes | Hardware Keystore ciphertexts, Ring-LWE lattice polynomials, Schnorr ZKP math transcripts & tamper test |

---

## 3. Cognitive & ADHD-Supportive Ergonomics

- **One Clear Next Step**: Every screen leads with a calm, reassuring banner and a single obvious primary action.
- **No Unsolicited Errors or Urgency**: Copy reassures users ("Saved safely on your phone", "Take it one step at a time") and explains what happens before pressing a button.
- **Airy Typography**: `Space Grotesk` + `Inter` with generous line heights (`1.45x`–`1.55x`) and comfortable paragraph spacing to aid reading flow.
- **Consistent Touch Targets**: All interactive icons, chips, and controls meet or exceed `48dp x 48dp`.
- **Instant Reversibility**: Switching between Guided and Technical mode or Light and Dark Calm theme never loses state.
