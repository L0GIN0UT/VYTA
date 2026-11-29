"""Rules for user-supplied text that is stored and shown back (names, keys)."""

# Ranges of code points that are never legitimate in a name: C0 controls (NUL breaks Postgres
# text), DEL and C1 controls, bidi embedding/override/isolate controls (spoofing), and lone
# surrogates (not encodable as UTF-8).
_FORBIDDEN_RANGES = (
    (0x0000, 0x001F),
    (0x007F, 0x009F),
    (0x202A, 0x202E),
    (0x2066, 0x2069),
    (0xD800, 0xDFFF),
)


def is_clean_text(value: str) -> bool:
    return not any(lo <= ord(c) <= hi for c in value for lo, hi in _FORBIDDEN_RANGES)
