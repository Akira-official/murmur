"""Generates src/main/resources/dev/murmur/codec/wordlist-v1.txt deterministically.

4096 pronounceable consonant-vowel-consonant-vowel words (12 bits each, fixed length 4).
Words containing substrings that chat filters commonly block are excluded, then 4096 are picked
by SHA-256 order (so the selection is even, not alphabetical) and written sorted.
"""
import hashlib, pathlib
C = "bdfghklmnprstvz" + "y"
V = "aeiou"
BLOCK = ["fag", "gay", "gey", "nig", "neg", "naz", "homo", "rap", "ped", "kik", "dik", "tit", "fuk", "fak",
         "kok", "kak", "pis", "pus", "kun", "lez", "hor", "hoe", "fap", "nob", "bum", "poo", "pee", "sek",
         "sex", "dum", "gun", "kil", "die", "dei", "god", "hel", "pen", "vag", "tot", "lol", "yid", "hit",
         "bom", "ass", "nud", "sut", "pop", "pup"]
words = [a + b + c + d for a in C for b in V for c in C for d in V]
words = [w for w in words if not any(s in w for s in BLOCK)]
words.sort(key=lambda w: hashlib.sha256(w.encode()).digest())
chosen = sorted(words[:4096])
assert len(chosen) == 4096 and len(set(chosen)) == 4096
out = pathlib.Path(__file__).resolve().parent.parent / "src/main/resources/dev/murmur/codec/wordlist-v1.txt"
out.write_text("\n".join(chosen) + "\n", encoding="ascii", newline="\n")
print(len(words), "candidates;", hashlib.sha256(out.read_bytes()).hexdigest())
