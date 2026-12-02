"""The compressed-segment part of nxnative's NSO loader, shared by the old readers."""
import hashlib

NSO_ZBIC = 0x80


def segment(module, flags, index, stored, size, name='NSO'):
    if not (flags >> index & 1):
        return stored
    if not (flags & NSO_ZBIC):
        import lz4.block

        return lz4.block.decompress(stored, uncompressed_size=size)
    what = f'{name}: ZBIC segment {index}'
    if len(stored) > size or size > 0x80000000:
        raise ValueError(f'{what} has an invalid stored or expanded length.')
    try:
        import zbic
    except ImportError:
        raise ValueError(f'{what} requires the optional zbic Python module.') from None
    try:
        payload = zbic.decompress(bytes(stored))
    except Exception as error:
        raise ValueError(f'{what} failed to decompress: {error}') from None
    if len(payload) != size:
        raise ValueError(f'{what} decoded to {len(payload)} bytes, expected {size}.')
    offset = 0xa0 + 0x20 * index
    if flags >> (3 + index) & 1 and hashlib.sha256(payload).digest() != module[offset:offset + 0x20]:
        raise ValueError(f'{what} does not match its SHA-256 in the NSO header.')
    return payload
