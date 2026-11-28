"""QIWI personal slicing server (slice-api).

Runs on the user's PC / mini-PC inside the LAN, receives a model from the
QIWI Android app, slices it with a pinned OrcaSlicer CLI using a QIDI Q2
profile mounted by the user, and returns the G-code as a verifiable artifact.

It NEVER talks to the printer.
"""

__version__ = "0.2.0"
API_VERSION = "v1"
