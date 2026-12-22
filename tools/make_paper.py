"""Builds docs/Murmur_Research_Paper.pdf (ReportLab). Run: python -I tools/make_paper.py"""
import os
import pathlib

import matplotlib
from reportlab.graphics.shapes import Drawing, Line, Polygon, Rect, String
from reportlab.lib import colors
from reportlab.lib.enums import TA_CENTER, TA_JUSTIFY
from reportlab.lib.pagesizes import letter
from reportlab.lib.styles import ParagraphStyle
from reportlab.lib.units import inch
from reportlab.pdfbase import pdfmetrics
from reportlab.pdfbase.ttfonts import TTFont
from reportlab.platypus import (KeepTogether, Paragraph, SimpleDocTemplate, Spacer, Table, TableStyle)

ROOT = pathlib.Path(__file__).resolve().parent.parent
OUT = ROOT / "docs" / "Murmur_Research_Paper.pdf"
FONT_DIR = pathlib.Path(matplotlib.__file__).parent / "mpl-data" / "fonts" / "ttf"

for name, file in [("Serif", "DejaVuSerif.ttf"), ("Serif-Bold", "DejaVuSerif-Bold.ttf"),
                   ("Serif-Italic", "DejaVuSerif-Italic.ttf"), ("Serif-BoldItalic", "DejaVuSerif-BoldItalic.ttf"),
                   ("Sans", "DejaVuSans.ttf"), ("Sans-Bold", "DejaVuSans-Bold.ttf"), ("Mono", "DejaVuSansMono.ttf")]:
    pdfmetrics.registerFont(TTFont(name, str(FONT_DIR / file)))
pdfmetrics.registerFontFamily("Serif", normal="Serif", bold="Serif-Bold", italic="Serif-Italic",
                              boldItalic="Serif-BoldItalic")

INK = colors.HexColor("#1b1f24")
ACCENT = colors.HexColor("#0f5e7a")
SOFT = colors.HexColor("#eaf3f6")
GRID = colors.HexColor("#b9c7cd")
WARN = colors.HexColor("#fdf3e3")

body = ParagraphStyle("body", fontName="Serif", fontSize=9.4, leading=12.6, alignment=TA_JUSTIFY, textColor=INK,
                      spaceAfter=5)
left = ParagraphStyle("left", fontName="Serif", fontSize=9.4, leading=12.6, alignment=0, textColor=INK,
                      spaceAfter=5)
small = ParagraphStyle("small", parent=body, fontSize=8.2, leading=10.6, alignment=0, spaceAfter=0)
h1 = ParagraphStyle("h1", fontName="Sans-Bold", fontSize=12.5, leading=15, textColor=ACCENT, spaceBefore=9,
                    spaceAfter=4)
h2 = ParagraphStyle("h2", fontName="Sans-Bold", fontSize=10.2, leading=13, textColor=INK, spaceBefore=6,
                    spaceAfter=3)
title_s = ParagraphStyle("title", fontName="Sans-Bold", fontSize=19, leading=23, alignment=TA_CENTER, textColor=INK)
sub_s = ParagraphStyle("sub", fontName="Serif-Italic", fontSize=10.5, leading=14, alignment=TA_CENTER,
                       textColor=colors.HexColor("#4a555c"))
eq_s = ParagraphStyle("eq", fontName="Serif", fontSize=9.6, leading=14, alignment=TA_CENTER, textColor=INK,
                      spaceBefore=2, spaceAfter=4)
mono = ParagraphStyle("mono", fontName="Mono", fontSize=7.8, leading=10, textColor=INK)
cap = ParagraphStyle("cap", fontName="Serif-Italic", fontSize=8.2, leading=10.5, alignment=TA_CENTER,
                     textColor=colors.HexColor("#4a555c"), spaceAfter=6)
plain_head = ParagraphStyle("ph", fontName="Sans-Bold", fontSize=8.4, leading=11, textColor=ACCENT)
plain_body = ParagraphStyle("pb", parent=body, fontSize=8.8, leading=11.6, spaceAfter=0)

story = []


def P(text, style=body):
    story.append(Paragraph(text, style))


def EQ(text):
    story.append(Paragraph(text, eq_s))


def plain(text, head="In plain English"):
    t = Table([[Paragraph(head, plain_head)], [Paragraph(text, plain_body)]], colWidths=[6.7 * inch])
    t.setStyle(TableStyle([("BACKGROUND", (0, 0), (-1, -1), SOFT), ("LINEBEFORE", (0, 0), (0, -1), 2.5, ACCENT),
                           ("LEFTPADDING", (0, 0), (-1, -1), 9), ("RIGHTPADDING", (0, 0), (-1, -1), 9),
                           ("TOPPADDING", (0, 0), (-1, 0), 5), ("BOTTOMPADDING", (0, -1), (-1, -1), 6),
                           ("TOPPADDING", (0, 1), (-1, 1), 1)]))
    story.append(KeepTogether([Spacer(1, 2), t, Spacer(1, 6)]))


def table(rows, widths, header=True, font_size=8.0):
    st = ParagraphStyle("cell", parent=small, fontSize=font_size, leading=font_size + 2.4)
    sth = ParagraphStyle("cellh", parent=st, fontName="Sans-Bold", textColor=colors.white)
    data = [[Paragraph(str(c), sth if (header and i == 0) else st) for c in r] for i, r in enumerate(rows)]
    t = Table(data, colWidths=[w * inch for w in widths], repeatRows=1 if header else 0)
    style = [("GRID", (0, 0), (-1, -1), 0.4, GRID), ("VALIGN", (0, 0), (-1, -1), "TOP"),
             ("LEFTPADDING", (0, 0), (-1, -1), 4), ("RIGHTPADDING", (0, 0), (-1, -1), 4),
             ("TOPPADDING", (0, 0), (-1, -1), 2.5), ("BOTTOMPADDING", (0, 0), (-1, -1), 3)]
    if header:
        style += [("BACKGROUND", (0, 0), (-1, 0), ACCENT)]
        for i in range(2, len(rows), 2):
            style.append(("BACKGROUND", (0, i), (-1, i), colors.HexColor("#f5f8f9")))
    t.setStyle(TableStyle(style))
    story.append(KeepTogether([t, Spacer(1, 6)]))


# ---------- diagrams ----------

def box(d, x, y, w, h, text, fill=SOFT, stroke=ACCENT, size=7.2, bold=False, color=INK):
    d.add(Rect(x, y, w, h, rx=4, ry=4, fillColor=fill, strokeColor=stroke, strokeWidth=0.8))
    lines = text.split("\n")
    total = len(lines) * (size + 1.6)
    for i, ln in enumerate(lines):
        d.add(String(x + w / 2, y + h / 2 + total / 2 - (i + 1) * (size + 1.6) + 2, ln,
                     fontName="Sans-Bold" if (bold and i == 0) else "Sans", fontSize=size, fillColor=color,
                     textAnchor="middle"))


def arrow(d, x1, y1, x2, y2, color=ACCENT):
    d.add(Line(x1, y1, x2, y2, strokeColor=color, strokeWidth=0.9))
    import math
    a = math.atan2(y2 - y1, x2 - x1)
    s = 4.2
    d.add(Polygon([x2, y2, x2 - s * math.cos(a - 0.4), y2 - s * math.sin(a - 0.4), x2 - s * math.cos(a + 0.4),
                   y2 - s * math.sin(a + 0.4)], fillColor=color, strokeColor=color))


def pipeline_diagram():
    W = 6.7 * inch
    d = Drawing(W, 3.35 * inch)
    send = ["Player types “@e meet at spawn”", "OutgoingHandler: prefix check, fail-closed",
            "Deflate + padding bucket", "MessageCrypto: AES-256-GCM + Ed25519",
            "FrameCodec: tag, mask, split into lines", "LineFormat: base64url or words",
            "SendQueue: one line every ~1.1 s"]
    recv = ["ALLOW_CHAT / ALLOW_GAME events", "findFrame: 4-byte tag check per channel",
            "Reassembler: bounded, 60 s timeout", "open(): GCM with sender UUID as AAD",
            "ReplayGuard: ±5 min, nonce memory", "authenticate(): Ed25519 vs contact key",
            "Show “[E2E] <Alex> meet at spawn” (not logged)"]
    green = colors.HexColor("#3c8a4a")
    bw, bh, step = 176, 20, 30
    top = 3.35 * inch - 34
    d.add(String(0, top + 26, "SEND PATH (client A)", fontName="Sans-Bold", fontSize=7.5, fillColor=ACCENT))
    d.add(String(W - bw, top + 26, "RECEIVE PATH (client B)", fontName="Sans-Bold", fontSize=7.5, fillColor=green))
    for i, t in enumerate(send):
        y = top - i * step
        box(d, 0, y, bw, bh, t, size=7.0)
        if i < len(send) - 1:
            arrow(d, bw / 2, y, bw / 2, y - step + bh)
    for i, t in enumerate(recv):
        y = top - i * step
        box(d, W - bw, y, bw, bh, t, size=7.0, fill=colors.HexColor("#eef6ee"), stroke=green)
        if i < len(recv) - 1:
            arrow(d, W - bw / 2, y, W - bw / 2, y - step + bh, green)
    sx, sw = bw + 22, W - 2 * bw - 44
    sy = top - 3 * step - 22
    box(d, sx, sy, sw, 64, "Minecraft server\n(untrusted)\n\nsees only noise:\n“Shhp T86f…” or\n“kabo zemi rotu…”",
        fill=WARN, stroke=colors.HexColor("#c58a2a"), bold=True, size=7.0)
    last = top - 6 * step
    arrow(d, bw, last + bh / 2, sx, sy + 20)
    arrow(d, sx + sw, sy + 44, W - bw, top + bh / 2, green)
    return d


def keys_diagram():
    d = Drawing(6.7 * inch, 1.95 * inch)
    box(d, 0, 100, 125, 32, "Group key G\n256-bit random", bold=True)
    box(d, 0, 50, 125, 38, "Identity (a, sk) + contact (B, PK)\nS = X25519(a, B)")
    box(d, 160, 72, 130, 42, "HKDF-SHA256\nsalt = “murmur/v2/hkdf-salt”\ninfo = label ‖ context", bold=True,
        fill=colors.white)
    arrow(d, 125, 116, 160, 100)
    arrow(d, 125, 69, 160, 86)
    outs = [("K_enc", "AES-256-GCM key"), ("K_tag", "frame tag HMAC key"), ("K_mask", "header mask HMAC key"),
            ("id", "16-byte channel id")]
    for i, (k, desc) in enumerate(outs):
        y = 118 - i * 28
        box(d, 322, y, 160, 20, k + "  —  " + desc, size=7.0)
        arrow(d, 290, 93, 322, y + 10)
    box(d, 0, 2, 482, 30, "Separately: master password → Argon2id (64 MiB, t = 3) → keystore file key "
        "(protects G, the identity and contacts on disk)", fill=WARN, stroke=colors.HexColor("#c58a2a"), size=7.2)
    return d


def frame_diagram():
    d = Drawing(6.7 * inch, 0.95 * inch)
    parts = [("T", 4, "tag 4 B", ACCENT), ("H′", 4, "masked header 4 B", colors.HexColor("#5b7d8a")),
             ("D", 20, "slice of the sealed blob (nonce ‖ ciphertext ‖ GCM tag)", colors.HexColor("#8fb3c0"))]
    x = 0
    scale = 6.7 * inch / 28
    for name, w, desc, c in parts:
        d.add(Rect(x, 30, w * scale, 26, fillColor=c, strokeColor=colors.white, strokeWidth=1))
        d.add(String(x + w * scale / 2, 39, name, fontName="Sans-Bold", fontSize=9, fillColor=colors.white,
                     textAnchor="middle"))
        d.add(String(x + w * scale / 2, 18, desc, fontName="Sans", fontSize=7, fillColor=INK, textAnchor="middle"))
        x += w * scale
    d.add(String(0, 62, "One chat line = one frame:", fontName="Sans-Bold", fontSize=7.5, fillColor=INK))
    d.add(String(0, 4, "H = msgId (24 bit) ‖ index (4 bit) ‖ total−1 (4 bit);   H′ = H ⊕ HMAC(K_mask, D)[0..4];   "
                       "T = HMAC(K_tag, H′ ‖ D)[0..4]", fontName="Serif", fontSize=7.6, fillColor=INK))
    return d


def figure(drawing, caption):
    story.append(KeepTogether([drawing, Paragraph(caption, cap)]))


# ---------- content ----------

story.append(Spacer(1, 6))
P("Murmur: End-to-End Encrypted Chat over an Untrusted Game Channel", title_s)
story.append(Spacer(1, 4))
P("Design, cryptographic construction, evaluation and lessons from a client-side Fabric mod for Minecraft 26.3 and 26.4",
  sub_s)
P("Murmur project · technical report · December 2026 · version 1.1.0-beta.1", sub_s)
story.append(Spacer(1, 8))

P("<b>Abstract.</b> Multiplayer game chat is a broadcast medium that the server operator can read, log and "
  "alter, and that every connected player can read. We present Murmur, a client-only modification that layers "
  "authenticated end-to-end encryption on top of unmodified Minecraft chat. Messages are compressed, padded, sealed "
  "with AES-256-GCM under keys derived by HKDF-SHA256, signed with Ed25519, split into frames that carry a keyed "
  "4-byte recognition tag and an HMAC-masked header, and finally encoded either as base64url or as pronounceable "
  "pseudo-words that fit the 256-character chat limit. Group conversations use a shared 256-bit key; private "
  "conversations use an X25519-derived pairwise channel. Keys are stored in an Argon2id-protected keystore. The "
  "design needs no server cooperation, emits no fixed marker, fails closed (never leaks plaintext on error) and "
  "bounds every resource an attacker can influence. We evaluate it with 74 unit tests (including RFC test vectors, "
  "fuzzing, tamper, replay and impersonation tests) and an automated in-game end-to-end test whose server-side "
  "recorder confirms that the server never receives plaintext. We discuss what the system does and does not protect "
  "(metadata, forward secrecy) and outline future work.")
plain("Normally anyone running a Minecraft server, and every player online, can read everything you type in chat. "
      "Murmur is a mod that scrambles your message on your own computer before it leaves, using the same kind of "
      "proven encryption that secure messaging apps use. Only friends who have the right key see the real text; "
      "everyone else, including the server, sees random characters or nonsense words. It also proves who wrote each "
      "message, so nobody can fake a message from your friend.")

P("1. Introduction and constraints", h1)
P("Game chat was not designed for privacy. A server can log every line, plugins can rewrite messages, and "
  "since chat signing was introduced, messages are attributable but still fully readable. Murmur asks: <i>can players "
  "obtain confidential, authenticated conversations without any change on the server?</i> The channel imposes hard "
  "constraints that shape the whole design:")
table([["Constraint", "Value / consequence"],
       ["Line length", "256 characters per chat message (SharedConstants.MAX_CHAT_LENGTH, verified for 26.3 and 26.4)."],
       ["Alphabet", "Printable characters only; no § or control characters; whitespace may be normalised."],
       ["Rate limit", "Vanilla allows ≈1 message/s sustained (bursts of ~10) before a spam kick."],
       ["Decoration", "Servers wrap lines (“[VIP] Alex » …”) or resend them as system messages without a sender."],
       ["No cooperation", "No server plugin, no custom packets: everything must look like ordinary chat."]],
      [1.3, 5.4])
P("<b>Contributions.</b> (i) A layered architecture that separates a pure-Java cryptographic core from game "
  "glue; (ii) a frame format with no fixed marker, keyed recognition and masked headers; (iii) two capacity-exact "
  "line encodings including a fixed-length 12-bit wordlist; (iv) sender binding through AEAD associated data plus "
  "Ed25519 signatures inside the ciphertext; (v) a fail-closed, resource-bounded implementation validated by unit and "
  "in-game tests.")

P("2. Threat model and goals", h1)
table([["Adversary", "Capabilities", "Murmur guarantees"],
       ["Server operator / plugins", "Read, log, drop, reorder, replay, rewrite any line; inject system messages.",
        "Cannot read content; tampering and replays are detected and discarded."],
       ["Other players (no key)", "Read all chat; repost lines under their own name.",
        "See only noise; reposts fail sender binding or replay checks."],
       ["Group-key holder", "Read and write group messages.",
        "Cannot impersonate a <i>contact</i> (signature check); cannot read pairwise DMs."],
       ["Local disk thief", "Copies config and keystore files.",
        "Keys encrypted under Argon2id + AES-GCM; offline guessing is memory-hard."]],
      [1.35, 2.6, 2.75])
P("<b>Non-goals.</b> Hiding metadata (who speaks, when, how often, approximate size), defending against a "
  "compromised client of a trusted contact, and evading server moderation. Section 9 discusses these limits.")
plain("We assume the server is hostile: it can read, store or change anything that passes through it. Murmur "
      "makes sure it can't read your messages and can't secretly change or replay them. What it cannot hide is that "
      "you sent <i>something</i>, when you sent it and roughly how long it was.")

P("3. System architecture", h1)
figure(pipeline_diagram(), "Figure 1. End-to-end pipeline. Left: sending on client A. Centre: the only thing the "
                           "server observes. Right: receiving and verifying on client B.")
P("The code is split into packages with a strict dependency rule, enforced by an automated architecture test: "
  "<font face='Mono'>crypto</font> and <font face='Mono'>codec</font> contain no Minecraft, Fabric or logging "
  "imports, so all security-critical logic is unit-testable without the game.")
table([["Package", "Responsibility"],
       ["crypto", "HKDF, ChannelKeys (sub-key separation), MessageCrypto (seal/open), Identity and PublicIdentity "
                  "(X25519/Ed25519), Kdf (Argon2id), ReplayGuard."],
       ["codec", "Compressor, LineFormat (base64url, wordlist), FrameCodec, Reassembler, MessageCodec (top-level "
                 "pipeline)."],
       ["storage", "Keystore file format, Vault (identity, group keys with rotation, contacts, channel cache)."],
       ["chat / command / gui", "Fabric event handlers, send queue, /murmur commands, five vanilla-widget screens."],
       ["mixin", "One injection: suppress vanilla's chat logging for decrypted lines only."]], [1.4, 5.3])
P("Integration uses Fabric API events only: <font face='Mono'>ClientSendMessageEvents.ALLOW_CHAT</font> intercepts "
  "outgoing text at the head of <font face='Mono'>ClientPacketListener.sendChat</font>; "
  "<font face='Mono'>ClientReceiveMessageEvents.ALLOW_CHAT/ALLOW_GAME</font> observe incoming player and system lines. "
  "Each API was verified against the actual game bytecode with <font face='Mono'>javap</font> before use.", left)
plain("Think of Murmur as an assembly line. Outgoing: your text is shrunk, padded, locked, signed, cut into "
      "chat-sized pieces, disguised and sent slowly. Incoming: Murmur spots its pieces, glues them back together, "
      "unlocks, checks the signature and freshness, then shows the real message. The 'lock and key' part lives in "
      "its own sealed-off code that doesn't touch the game at all, which makes it much easier to test thoroughly.")

P("4. Cryptographic construction", h1)
P("4.1 Key derivation", h2)
P("Every channel secret <i>S</i> (a group key or a pairwise shared secret) is expanded with HKDF-SHA256 "
  "[RFC 5869] into independent purpose keys. With PRK the pseudo-random key and ‖ concatenation:")
EQ("PRK = HMAC-SHA256(salt, S),   T(0) = ε,   T(i) = HMAC-SHA256(PRK, T(i−1) ‖ info ‖ i)")
EQ("K<sub>p</sub> = first L bytes of T(1) ‖ T(2) ‖ …,   info = “murmur/v2/⟨kind⟩/⟨p⟩” ‖ context,   "
   "p ∈ {enc, tag, mask, id}")
figure(keys_diagram(), "Figure 2. Key hierarchy. No key is used for two purposes; the keystore key is independent.")
P("For a private channel between Alice (secret <i>a</i>, public <i>A</i>) and Bob (<i>b</i>, <i>B</i>), both "
  "compute the same X25519 [RFC 7748] secret and bind it to both identities in canonical order, so a key confusion "
  "between different pairs is impossible:")
EQ("S<sub>AB</sub> = X25519(a, B) = X25519(b, A),   context = “pair-context” ‖ min(P<sub>A</sub>, P<sub>B</sub>) ‖ "
   "max(P<sub>A</sub>, P<sub>B</sub>)")
P("where P<sub>X</sub> is X's X25519 ‖ Ed25519 public key pair. An all-zero shared secret (small-order point) is "
  "rejected.")
P("4.2 Sealing a message", h2)
P("Let <i>u</i> be the sender's server-side UUID, <i>t</i> a millisecond timestamp, <i>m</i> the (possibly "
  "deflated) body and <i>f</i> the flag byte. With a fresh 96-bit nonce <i>n</i> from a CSPRNG:")
EQ("σ = Ed25519.Sign(sk<sub>u</sub>, “murmur/v2/sig” ‖ id ‖ u ‖ f ‖ t ‖ |m| ‖ m)")
EQ("P = f ‖ t ‖ |m| ‖ m ‖ σ ‖ 0<super>k</super>,     AAD = “murmur/v2/msg” ‖ kind ‖ id ‖ u")
EQ("blob = n ‖ AES-256-GCM(K<sub>enc</sub>; n, P, AAD)       (128-bit authentication tag)")
P("The sender UUID is authenticated but never transmitted: the receiver supplies the UUID reported by the server, "
  "or, for system lines, tries each online player and contact. Zero padding 0<super>k</super> must be all-zero on decryption, and "
  "unknown flag bits are rejected, removing any malleable slack.")
plain("Each message gets its own random 'nonce' so the same text never encrypts the same way twice. AES-GCM both "
      "hides the text and acts like a tamper-evident seal: change one bit and decryption fails. The sender's "
      "identity is glued into that seal without being written out, and a digital signature, hidden inside the "
      "encryption, proves which friend wrote it.")
P("4.3 Frames and disguise", h2)
figure(frame_diagram(), "Figure 3. Frame layout. Every visible byte depends on a random nonce or a keyed HMAC.")
P("A receiver holding channel keys recomputes <i>T</i> over the rest of the frame and compares in constant time. "
  "A non-matching line costs one HMAC per channel and is ignored. The header is masked with a value derived from the "
  "frame's own random-looking data, so message id, position and count are hidden from outsiders.")
P("4.4 Keystore", h2)
EQ("K<sub>file</sub> = Argon2id(password, salt<sub>128</sub>, m = 65 536 KiB, t = 3, p = 1)   [RFC 9106]")
EQ("file = header ‖ n ‖ AES-256-GCM(K<sub>file</sub>; n, JSON, AAD = header ‖ n)")
P("The header (magic, format, KDF parameters, salt) is authenticated, and parameters read from disk are bounded "
  "(8 MiB–1 GiB, t ≤ 20) so a crafted file cannot exhaust memory. The KDF runs on a background thread.")
plain("Your keys sit in a file locked by your master password. Turning a password into a key is deliberately "
      "slow and memory-hungry (Argon2id), so someone who steals the file can't try billions of passwords quickly. "
      "This happens in the background so the game never freezes.")

P("5. Transport capacity and statistical analysis", h1)
P("<b>Capacity.</b> base64url carries 6 bits per character; the wordlist uses 4096 words of exactly four letters "
  "(12 bits) separated by spaces:")
EQ("C<sub>compact</sub> = ⌊256 · 6 / 8⌋ = 192 bytes,     C<sub>words</sub> = ⌊⌊(256+1)/5⌋ · 12 / 8⌋ = ⌊51 · 1.5⌋ "
   "= 76 bytes")
P("Fixed-length words make capacity exact, eliminating a class of overflow bugs. A frame of <i>n</i> bytes needs "
  "w = ⌈2n/3⌉ words, which decode to ⌊3w/2⌋ bytes; this round-trips iff n mod 3 ≠ 2, so such sizes are never "
  "emitted. With 8 header bytes per frame the per-line blob capacity is 184 (compact) or 68 (words) bytes.")
P("<b>Padding and chunking.</b> For a body of |m| bytes and s ∈ {0,1} indicating a signature:")
EQ("B<sub>min</sub> = 12 + 16 + 11 + |m| + 64s,     N = ⌈B<sub>min</sub> / C<sub>d</sub>⌉ ≤ 16")
P("Single-frame messages are padded up to fixed buckets (64/96/128/184 bytes compact; 44/56/68 words); "
  "multi-frame messages fill every frame. Hence every one-line message has one of only four (compact) or three (words) lengths.")
table([["Message", "Body (deflated)", "B<sub>min</sub>", "Compact lines", "Words lines"],
       ["“hi”", "2 B", "105 B", "1 (128-B bucket)", "2"],
       ["“meet at the village near spawn”", "≈30 B", "≈133 B", "1 (184-B bucket)", "2"],
       ["256-char English paragraph", "≈170 B", "≈273 B", "2", "5"]], [2.2, 1.1, 0.8, 1.35, 1.25])
P("<b>Error probabilities.</b> The recognition tag is 32 bits, so for L lines and c channels the expected number "
  "of false matches is L·c·2<super>−32</super>; at 1000 lines/hour and 10 channels this is ≈2.3·10<super>−6</super> "
  "per hour, and a false match is still rejected by GCM. With random 96-bit nonces, the collision probability "
  "after q messages under one key is about q²/2<super>97</super>; for q = 10<super>6</super> that is "
  "≈6·10<super>−18</super>, far below NIST's 2<super>−32</super> guidance [SP 800-38D].")
P("<b>Empirical indistinguishability.</b> Encrypting the same plaintext 1000 times produced 1000 distinct lines "
  "with more than 950 distinct 3-character (compact) or 2-word (words) prefixes, and a χ² goodness-of-fit test over all "
  "≈130 000 frame bytes stays below the test's threshold of 360 (for 255 degrees of freedom the 99.9% critical "
  "value is ≈330; the threshold is deliberately loose so the randomised test very rarely fails by chance). These are "
  "sanity checks, not proofs: the security argument rests on the primitives, not on statistics.")
plain("A chat line holds about 192 bytes as random characters, or 76 bytes as words, so word-style messages need "
      "more lines. Short messages are padded to one of a few fixed sizes, so their real length is only roughly visible. The odds of Murmur mistaking an "
      "ordinary chat line for one of its own are about one in four billion per line, and even then the decryption "
      "check catches it. Tests confirmed the output looks statistically random.")

P("6. Authentication and replay rules", h1)
table([["Situation", "Rule", "Result"],
       ["Sender UUID is us", "Signature must verify with our own identity.", "Green badge, or reject."],
       ["Pairwise channel", "Sender must be that contact (or us) and signature must verify.",
        "[DM] with a purple name, or reject."],
       ["Sender is a known contact", "Signature mandatory, must match the stored Ed25519 key.",
        "Green (verified) / aqua (unverified), or reject + impersonation warning."],
       ["Unknown sender in group", "Only the group key vouches for it.", "Gold [E2E?] or hidden (setting)."],
       ["Any message", "|now − t| ≤ 5 min and nonce unseen (4096-entry, 10-min memory).",
        "Replays discarded silently; wrong-clock messages discarded with a notice."]], [1.55, 3.05, 2.1])
P("Why a 10-minute memory suffices: a message first accepted at time T has t ≤ T + 5 min, so any replay after "
  "T + 10 min has t < now − 5 min and fails freshness without needing the stored nonce.")

P("7. Engineering for robustness", h1)
P("<b>Fail-closed sending.</b> Once text is destined for encryption (prefix, DM prefix, encrypt-all), the "
  "plaintext is cancelled unconditionally; locked keystore, missing key or contact, over-length input, a full queue "
  "or any exception produce an error message and send nothing. Mistyped prefixes, and chat commands such as /msg in "
  "encrypt-all mode, are held back until the player repeats them on purpose. <b>Bounded resources.</b> Reassembler: ≤64 partial "
  "messages, ≤64 KiB, 60 s timeout, conflict detection; decompression capped at 4 KiB; candidate scanning bounded "
  "per line; sender trial decryption capped at 1000 UUIDs and run only after a frame is authenticated and complete. "
  "<b>No secrets in transit or logs.</b> Keys move only via clipboard and passwords only via a masked screen, "
  "because Fabric forwards unparsable client commands to the server. A one-method mixin keeps decrypted lines out of "
  "<font face='Mono'>latest.log</font>. <b>No lag.</b> Per incoming line the cost is a few HMACs; Argon2id runs "
  "off-thread with results marshalled back to the client thread.")

P("8. Evaluation", h1)
table([["Suite", "Scope", "Result"],
       ["Unit (74 tests, ≈2 s)", "RFC 5869 & RFC 9106 vectors; every bit-flip; truncation; 17 000+ fuzz inputs; "
                                 "reassembler flood (10<super>5</super> frames); impersonation; replay; keystore "
                                 "tamper; config migration; architecture & no-secret-logging grep.", "All pass"],
       ["In-game E2E (18 steps)", "Real 26.3 and 26.4.1 clients + integrated server with a server-side recorder of every chat "
                                  "line received; GUI driven by button clicks with screenshots.",
        "All pass; server never saw plaintext"]], [1.5, 4.0, 1.2])
P("The in-game test exercised: blocking before setup, keystore creation, client commands, single- and multi-line "
  "messages in both styles, encrypt-all, replay and forged-signature rejection, tampered lines, lock and wrong "
  "password, encryption at rest, and every screen. It also <b>found a real defect</b>: vanilla Minecraft writes every "
  "chat line, including our locally displayed plaintext, to the log file. The fix was the logging mixin; the log is "
  "now read and checked for plaintext at the end of every run. A later review of the finished mod found more leaks "
  "that no test had looked for: a prefix typed as “@E” or without its space, /msg in encrypt-all mode, and "
  "encrypt-all switching off on disconnect all sent readable text. Version 1.1 fixes these and tests each one.")
plain("We tested the cryptography with official reference values, attacked it with tens of thousands of random "
      "and tampered inputs, and ran a robot inside the real game that chats, attacks and clicks through the main screens, "
      "while a recorder on the server checked it never received a readable message. That robot caught a genuine "
      "privacy leak (Minecraft's own log file), which we fixed.")

P("9. Privacy impact and limitations", h1)
table([["Property", "Vanilla chat", "Vanilla /msg", "Murmur group", "Murmur DM"],
       ["Server can read content", "Yes", "Yes", "No", "No"],
       ["Other players can read", "Yes", "No", "Only key holders", "Only the contact"],
       ["Tampering detected", "Partly (signing)", "Partly", "Yes (AEAD)", "Yes (AEAD)"],
       ["Sender authenticity", "Server-attested", "Server-attested", "Signed if contact", "Signed"],
       ["Replay protection", "Limited", "Limited", "Yes", "Yes"],
       ["Metadata hidden", "No", "No", "No (padded sizes)", "No (padded sizes)"]], [1.7, 1.1, 1.1, 1.4, 1.4])
P("Murmur moves chat from <i>readable by everyone on the path</i> to <i>readable only by the intended people</i>, "
  "with integrity and authenticity guarantees vanilla chat cannot offer against the server. Its limits are equally "
  "important: (1) metadata (who, when, how often, size class) remains visible; (2) there is no forward secrecy, so a "
  "leaked key exposes recorded history; (3) group-key holders can read all group traffic and write as unknown "
  "senders; (4) servers can block or rate-limit gibberish, and many prohibit it; (5) a forgotten master password "
  "loses the keys; (6) other mods on the same computer can see text before it is encrypted. "
  " Signed-chat servers and sessions between two real players have "
  "not been tested yet: the in-game test simulates the second player.")

P("10. Lessons learned", h1)
P("<b>Verify, don't remember.</b> Minecraft 26.3 moved screen handling to <font face='Mono'>Gui.setScreen</font> and "
  "replaced rendering methods; checking bytecode first avoided a class of runtime crashes. <b>The platform leaks.</b> "
  "The most serious bug was not in our cryptography but in the host application's logging; end-to-end testing that "
  "inspects every output channel is essential. <b>Constraints drive design.</b> Fixed-length words turned a fragile "
  "variable-capacity packing problem into exact arithmetic. <b>Fail closed by construction.</b> Cancelling plaintext "
  "before attempting encryption makes the safe behaviour the default. <b>Usability is security.</b> Clipboard-only "
  "key transfer and fingerprint verification exist because the obvious UX (typing keys in chat) would leak them. <b>Ask what the user meant.</b> Our cryptography "
  "was sound while a one-character typo could still send a secret in the clear; the input box is part of the threat "
  "model.")

P("11. Future work", h1)
table([["Direction", "Idea"],
       ["Forward secrecy", "Signal-style Double Ratchet for DMs; sender keys with periodic rotation for groups."],
       ["Group management", "Adopt MLS [RFC 9420] for scalable membership changes and post-compromise security."],
       ["Post-quantum", "Hybrid X25519 + ML-KEM key agreement and a PQ signature option."],
       ["Better disguise", "Natural-language steganography (plausible sentences) instead of pseudo-words; "
                           "must stay within server rules."],
       ["Key exchange UX", "QR codes / short authentication strings; contact discovery via signed key bundles."],
       ["Assurance", "Formal protocol model (Tamarin/ProVerif), external audit, reproducible builds, multi-version "
                     "CI including real secure-chat servers."]], [1.4, 5.3])

P("12. Conclusion", h1)
P("Murmur shows that strong, standard end-to-end encryption can be retrofitted onto a constrained, hostile, "
  "broadcast chat channel entirely on the client: vetted primitives, strict key separation, authenticated sender "
  "binding, marker-free framing, exact-capacity encodings and fail-closed engineering combine into a system whose "
  "security claims are backed by reference vectors, adversarial tests and in-game verification, and whose limits "
  "are stated plainly.")
plain("Murmur turns public game chat into private conversations between people who trust each other, using the "
      "same building blocks as modern secure messengers, without needing the server's permission. It hides what you "
      "say, proves who said it and catches tampering; it does not hide that you are talking.", head="Summary")

P("References", h2)
refs = ["[RFC 5869] Krawczyk, Eronen. HMAC-based Extract-and-Expand Key Derivation Function (HKDF), 2010.",
        "[RFC 7748] Langley, Hamburg, Turner. Elliptic Curves for Security (X25519), 2016.",
        "[RFC 8032] Josefsson, Liusvaara. Edwards-Curve Digital Signature Algorithm (Ed25519), 2017.",
        "[RFC 9106] Biryukov, Dinu, Khovratovich, Josefsson. Argon2 Memory-Hard Function, 2021.",
        "[SP 800-38D] Dworkin. NIST: Galois/Counter Mode (GCM) and GMAC, 2007.",
        "[RFC 4648] Josefsson. The Base16, Base32, and Base64 Data Encodings, 2006.",
        "[RFC 1951] Deutsch. DEFLATE Compressed Data Format Specification, 1996.",
        "[RFC 9420] Barnes et al. The Messaging Layer Security (MLS) Protocol, 2023.",
        "[Signal] Marlinspike, Perrin. The Double Ratchet Algorithm, 2016."]
for r in refs:
    P(r, small)


def on_page(canvas, doc):
    canvas.saveState()
    canvas.setFont("Sans", 7.2)
    canvas.setFillColor(colors.HexColor("#6b777d"))
    canvas.drawString(0.85 * inch, 0.5 * inch, "Murmur — End-to-End Encrypted Game Chat · technical report")
    canvas.drawRightString(letter[0] - 0.85 * inch, 0.5 * inch, str(doc.page))
    canvas.setStrokeColor(GRID)
    canvas.setLineWidth(0.4)
    canvas.line(0.85 * inch, 0.62 * inch, letter[0] - 0.85 * inch, 0.62 * inch)
    canvas.restoreState()


OUT.parent.mkdir(parents=True, exist_ok=True)
doc = SimpleDocTemplate(str(OUT), pagesize=letter, leftMargin=0.9 * inch, rightMargin=0.9 * inch,
                        topMargin=0.7 * inch, bottomMargin=0.8 * inch,
                        title="Murmur: End-to-End Encrypted Chat over an Untrusted Game Channel",
                        author="Murmur project", subject="Technical report")
doc.build(story, onFirstPage=on_page, onLaterPages=on_page)
print(OUT)
