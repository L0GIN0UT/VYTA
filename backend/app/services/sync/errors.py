class OpRejected(Exception):
    """A single op cannot be applied; the rest of the batch is unaffected.

    `detail` is a field or constraint name, never a user-supplied value.
    """

    def __init__(self, code: str, detail: str | None = None) -> None:
        super().__init__(code)
        self.code = code
        self.detail = detail
