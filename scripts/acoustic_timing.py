"""Shared first-tone acceptance for physical phone/desktop FT8 checks."""

MAX_ONSET_ERROR_MS = 200
MAX_ANCHOR_SPREAD_MS = 30

# Score a margin beyond both limits so an out-of-range peak cannot be
# mistaken for an on-time waveform at the edge of the search.
SEARCH_RADIUS_MS = MAX_ONSET_ERROR_MS + 50


def check_onset(error_ms, spread_ms):
    if not (abs(error_ms) <= MAX_ONSET_ERROR_MS and 0 <= spread_ms < MAX_ANCHOR_SPREAD_MS):
        raise AssertionError(f"First-tone error {error_ms:.2f} ms, timestamp spread {spread_ms:.2f} ms")
