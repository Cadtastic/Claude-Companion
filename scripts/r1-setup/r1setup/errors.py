"""Errors the command line reports without a stack trace."""

from __future__ import annotations


class SetupError(Exception):
    """A step could not be completed. The message says what to do next."""


class Aborted(SetupError):
    """The person declined a confirmation. Nothing further was changed."""
