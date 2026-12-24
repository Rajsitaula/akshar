#!/usr/bin/env python3
# Copyright (C) 2026 The Akshar Contributors
# SPDX-License-Identifier: Apache-2.0
"""The AKLM binary language model format, version 1: writer and reference reader.

All integers are little-endian. The file is read in place; nothing in it needs to be unpacked.

File header (28 bytes), then the section table (12 bytes a section):
    0   4  magic "AKLM"
    4   2  format version (1)
    6   1  layout of the word table (1 byte columns, 2 bit-packed rows)
    7   1  order of the word model (1..4)
    8   4  file length in bytes
    12  4  CRC-32 (zlib polynomial) of bytes 16 .. file length
    16  4  vocabulary size, the five special ids included
    20  1  order of the character model (0: none)
    21  3  reserved, zero
    24  4  number of sections
    28     sections: 4-byte tag, u32 offset from file start, u32 length

Sections: ``VOCB`` vocabulary, ``NGRM`` word n-gram table, ``CHRM`` character n-gram table,
``TOPU`` most probable unigrams, ``META`` UTF-8 JSON with the build description, ``MIXW`` (optional)
one float32: the weight of this model when several model files are mixed at run time. A reader
ignores sections it does not know.

N-gram table (``NGRM`` and ``CHRM``), offsets from the start of the table:
    0   1  order            1  layout            2  reserved (zero)
    4   4  number of symbols (order-1 entries)
    8      one 32-byte descriptor for each order 1..4 (unused orders are zero):
             u32 count
             u8 word width, u8 probability width, u8 backoff width, u8 child-begin width
                (bytes in layout 1, bits in layout 2; probability and backoff are 8 or 16 bits)
             u32 offset of the word column   (layout 2: of the rows)
             u32 offset of the probability column
             u32 offset of the backoff column
             u32 offset of the child-begin column
             u32 offset of the probability decode table
             u32 offset of the backoff decode table
    136    decode tables and data
A decode table for 8-bit codes is 256 float32 values (natural-log); for 16-bit codes it is two
float32 values ``minimum`` and ``step`` and the value of code c is ``minimum + c * step``.

Entries of order k are sorted by their words; entry i of order k has its children (the same
words followed by one more) at ``begin[i] .. begin[i + 1]`` of order k + 1, so the child-begin
column of every order but the last has ``count + 1`` values. Order 1 is indexed by symbol id and
has no word column. In layout 2 one row holds word, probability, backoff, child-begin in this
order, least significant bit first, and the rows are followed by 8 zero bytes.

Vocabulary section:
    0   4  number of words (vocabulary size - 5)
    4   4  block size B (16)
    8   4  number of blocks
    12  4  length of the string pool
    16  4  number of written forms that differ from their key
    20     u32 pool offset of every block
    ...    string pool: the model keys in code point order, front-coded in blocks of B. The first
           key of a block is ``length, bytes``; every other key is ``shared prefix length, suffix
           length, suffix bytes``. One byte a character: U+0900..U+097F is 0x00..0x7F.
    ...    written forms: u24 word id (ascending) for each, then u32 offset for each, then the
           forms as ``length, bytes`` with 0x80 for ZWNJ and 0x81 for ZWJ.
The id of a word is 5 + its position in the pool.
"""

from __future__ import annotations

import json
import math
import struct
import sys
import zlib
from array import array
from bisect import bisect_left
from typing import Dict, List, Optional, Sequence, Tuple

MAGIC = b"AKLM"
VERSION = 1
LAYOUT_COLUMNS = 1
LAYOUT_BITS = 2
HEADER_LEN = 28
TABLE_HEADER_LEN = 8 + 4 * 32
BLOCK_SIZE = 16
SPECIAL_COUNT = 5
MAX_ORDER = 4
STATE_BITS = 21
STATE_MASK = (1 << STATE_BITS) - 1
MIN_PROB = 1e-30

ZWNJ = "\u200C"
ZWJ = "\u200D"


class FormatError(ValueError):
    """The bytes are not a valid AKLM file."""


# --------------------------------------------------------------------------------------------
# Quantisation
# --------------------------------------------------------------------------------------------


def _lloyd_codebook(values: Sequence[float], levels: int, fixed_zero: bool, power: float = 0.0) -> List[float]:
    """A codebook of at most ``levels`` values minimising the squared error (Lloyd's algorithm on
    a fine histogram). With ``fixed_zero`` the first code is exactly 0.0. A value ``v`` weighs
    ``exp(power * v)``: 0 counts every value once, 0.5 weighs a log probability by the square
    root of the probability, which puts more levels where the probable entries are."""
    free = levels - 1 if fixed_zero else levels
    distinct = sorted(set(values))
    if fixed_zero:
        distinct = [v for v in distinct if v != 0.0]
    if len(distinct) <= free:
        book = distinct
    else:
        low = distinct[0]
        high = distinct[-1]
        bins = 1 << 14
        scale = (bins - 1) / (high - low)
        weight: List[float] = [0] * bins
        total = [0.0] * bins
        exp = math.exp
        for value in values:
            if fixed_zero and value == 0.0:
                continue
            index = int((value - low) * scale)
            if power:
                w = exp(power * value)
                weight[index] += w
                total[index] += value * w
            else:
                weight[index] += 1
                total[index] += value
        used = [i for i in range(bins) if weight[i]]
        if len(used) <= free:
            book = [total[i] / weight[i] for i in used]
        else:
            # start from equal-population cells
            population = sum(weight[i] for i in used)
            book = []
            acc = 0
            cell_weight = 0
            cell_total = 0.0
            target = population / free
            for i in used:
                cell_weight += weight[i]
                cell_total += total[i]
                acc += weight[i]
                if acc >= target * (len(book) + 1) and len(book) < free - 1:
                    book.append(cell_total / cell_weight)
                    cell_weight = 0
                    cell_total = 0.0
            if cell_weight:
                book.append(cell_total / cell_weight)
            centers = [total[i] / weight[i] for i in used]
            weights = [weight[i] for i in used]
            for _ in range(40):
                sums = [0.0] * len(book)
                counts: List[float] = [0] * len(book)
                cell = 0
                last = len(book) - 1
                for center, w in zip(centers, weights):
                    while cell < last and abs(book[cell + 1] - center) <= abs(book[cell] - center):
                        cell += 1
                    sums[cell] += center * w
                    counts[cell] += w
                updated = [sums[i] / counts[i] if counts[i] else book[i] for i in range(len(book))]
                if updated == book:
                    break
                book = updated
            book = sorted(set(book))
    if fixed_zero:
        book = [0.0] + book
    return book


#: Weight of a log probability when the 8-bit codebook is made: ``exp(PROB_WEIGHT_POWER * v)``.
#: Counting every stored n-gram once puts nearly all levels among the rare ones and leaves a
#: handful for the most frequent words; the square root was measured to give the perplexity of
#: 16-bit codes (docs/linguistics/LANGUAGE_MODEL.md, section 7).
PROB_WEIGHT_POWER = 0.5


class Quantizer:
    """Maps natural-log values to 8-bit codebook indices or 16-bit linear codes.

    A probability level (``fixed_zero`` false) decodes to the logarithm of the mean probability
    of the values that fall in its cell, so the probability mass of a cell is kept. A backoff
    level (``fixed_zero`` true) decodes to the mean of the logarithms."""

    def __init__(self, values: Sequence[float], bits: int, fixed_zero: bool, levels: int = 256) -> None:
        """``levels`` is the number of codebook entries an 8-bit code may use. Fewer than 256
        measures what a narrower code would cost; the file layout does not change."""
        self.bits = bits
        self.fixed_zero = fixed_zero
        if not 2 <= levels <= 256:
            raise ValueError("levels must be 2..256")
        if bits == 8:
            book = _lloyd_codebook(values, levels, fixed_zero, 0.0 if fixed_zero else PROB_WEIGHT_POWER)
            start = 1 if fixed_zero else 0
            self._sorted = book[start:]
            self._offset = start
            self._mid = [(a + b) / 2.0 for a, b in zip(self._sorted, self._sorted[1:])]
            if not fixed_zero and self._sorted:
                sums = [0.0] * len(book)
                members = [0] * len(book)
                for value in values:
                    cell = bisect_left(self._mid, value)
                    sums[cell] += math.exp(value)
                    members[cell] += 1
                book = [math.log(sums[i] / members[i]) if members[i] else book[i] for i in range(len(book))]
            self.book = [struct.unpack("<f", struct.pack("<f", v))[0] for v in book]
        elif bits == 16:
            low = min(values) if len(values) else 0.0
            high = max(values) if len(values) else 0.0
            if fixed_zero:
                low = min(low, 0.0)
                high = max(high, 0.0)
            step = (high - low) / 65535.0 if high > low else 1.0
            if fixed_zero:
                low = -round(-low / step) * step  # zero falls exactly on a code
            self.minimum = struct.unpack("<f", struct.pack("<f", low))[0]
            self.step = struct.unpack("<f", struct.pack("<f", step))[0]
        else:
            raise ValueError("bits must be 8 or 16")

    def encode(self, value: float) -> int:
        if self.bits == 8:
            if self.fixed_zero and value == 0.0:
                return 0
            if not self._sorted:
                return 0
            return self._offset + bisect_left(self._mid, value)
        code = int(round((value - self.minimum) / self.step))
        return 0 if code < 0 else 65535 if code > 65535 else code

    def decode(self, code: int) -> float:
        if self.bits == 8:
            return self.book[code]
        return self.minimum + code * self.step

    def table_bytes(self) -> bytes:
        if self.bits == 8:
            book = self.book + [0.0] * (256 - len(self.book))
            return struct.pack("<256f", *book)
        return struct.pack("<2f", self.minimum, self.step)


# --------------------------------------------------------------------------------------------
# Writer
# --------------------------------------------------------------------------------------------


def _bytes_for(max_value: int) -> int:
    if max_value < (1 << 8):
        return 1
    if max_value < (1 << 16):
        return 2
    if max_value < (1 << 24):
        return 3
    return 4


def _bits_for(max_value: int) -> int:
    return max(1, max_value.bit_length())


def _column(values: Sequence[int], width: int) -> bytes:
    if width == 1:
        return bytes(values)
    if width == 2 or width == 4:
        column = array("H" if width == 2 else "I", values)
        if column.itemsize != width:
            return struct.pack("<%d%s" % (len(values), "H" if width == 2 else "I"), *values)
        if sys.byteorder == "big":
            column.byteswap()
        return column.tobytes()
    out = bytearray(3 * len(values))
    out[0::3] = bytes(v & 0xFF for v in values)
    out[1::3] = bytes((v >> 8) & 0xFF for v in values)
    out[2::3] = bytes((v >> 16) & 0xFF for v in values)
    return bytes(out)


def encode_table(model, layout: int, prob_bits: int, bow_bits: int, levels: int = 256) -> bytes:
    """Serialises an ``estimate.NgramModel`` (or anything with the same arrays)."""
    order = model.order
    log = math.log
    floor = MIN_PROB
    body: List[bytes] = []
    offset = TABLE_HEADER_LEN
    descriptors: List[bytes] = []

    def add(blob: bytes) -> int:
        nonlocal offset
        start = offset
        body.append(blob)
        offset += len(blob)
        return start

    for k in range(1, order + 1):
        count = model.count(k)
        probs = model.probs[k]
        positive = [p for p in probs if p > floor]
        low = min(positive) if positive else floor
        log_probs = [log(p) if p > floor else log(low) for p in probs]
        prob_q = Quantizer(log_probs, prob_bits, fixed_zero=False, levels=levels)
        prob_codes = [prob_q.encode(v) for v in log_probs]
        has_children = k < order
        bow_codes: List[int] = []
        begins: List[int] = []
        bow_q: Optional[Quantizer] = None
        if has_children:
            log_bows = [log(b) if b != 1.0 else 0.0 for b in model.bows[k]]
            bow_q = Quantizer(log_bows, bow_bits, fixed_zero=True, levels=levels)
            bow_codes = [bow_q.encode(v) for v in log_bows]
            begins = list(model.begins[k])
        words = list(model.words[k]) if k >= 2 else []
        off_prob_table = add(prob_q.table_bytes())
        off_bow_table = add(bow_q.table_bytes()) if bow_q is not None else 0
        if layout == LAYOUT_COLUMNS:
            word_width = _bytes_for(model.vocab_size - 1) if k >= 2 else 0
            begin_width = _bytes_for(model.count(k + 1)) if has_children else 0
            off_words = add(_column(words, word_width)) if k >= 2 else 0
            off_probs = add(_column(prob_codes, prob_bits // 8))
            off_bows = add(_column(bow_codes, bow_bits // 8)) if has_children else 0
            off_begins = add(_column(begins, begin_width)) if has_children else 0
            descriptors.append(
                struct.pack(
                    "<I4B6I",
                    count,
                    word_width,
                    prob_bits // 8,
                    bow_bits // 8 if has_children else 0,
                    begin_width,
                    off_words,
                    off_probs,
                    off_bows,
                    off_begins,
                    off_prob_table,
                    off_bow_table,
                )
            )
        elif layout == LAYOUT_BITS:
            word_width = _bits_for(model.vocab_size - 1) if k >= 2 else 0
            begin_width = _bits_for(model.count(k + 1)) if has_children else 0
            row_bits = word_width + prob_bits + ((bow_bits + begin_width) if has_children else 0)
            rows = count + 1 if has_children else count
            big = 0
            shift = 0
            chunks: List[bytes] = []
            pending_bits = 0
            # Pack in pieces so the big integer stays small.
            for i in range(rows):
                row = 0
                bit = 0
                if i < count:
                    if k >= 2:
                        row |= words[i]
                        bit += word_width
                    row |= prob_codes[i] << bit
                    bit += prob_bits
                    if has_children:
                        row |= bow_codes[i] << bit
                        bit += bow_bits
                        row |= begins[i] << bit
                else:
                    row |= begins[i] << (word_width + prob_bits + bow_bits)
                big |= row << shift
                shift += row_bits
                if shift >= 4096:
                    whole = shift // 8
                    chunks.append((big & ((1 << (8 * whole)) - 1)).to_bytes(whole, "little"))
                    big >>= 8 * whole
                    shift -= 8 * whole
                pending_bits = shift
            if pending_bits:
                chunks.append(big.to_bytes((pending_bits + 7) // 8, "little"))
            chunks.append(bytes(8))
            off_rows = add(b"".join(chunks))
            descriptors.append(
                struct.pack(
                    "<I4B6I",
                    count,
                    word_width,
                    prob_bits,
                    bow_bits if has_children else 0,
                    begin_width,
                    off_rows,
                    0,
                    0,
                    0,
                    off_prob_table,
                    off_bow_table,
                )
            )
        else:
            raise ValueError("unknown layout")
    while len(descriptors) < MAX_ORDER:
        descriptors.append(bytes(32))
    header = struct.pack("<4BI", order, layout, 0, 0, model.vocab_size) + b"".join(descriptors)
    return header + b"".join(body)


def _encode_chars(text: str, with_joiners: bool) -> bytes:
    out = bytearray()
    for c in text:
        if c == ZWNJ:
            if with_joiners:
                out.append(0x80)
        elif c == ZWJ:
            if with_joiners:
                out.append(0x81)
        else:
            code = ord(c) - 0x0900
            if not 0 <= code < 0x80:
                raise ValueError("not a Devanagari word: %r" % text)
            out.append(code)
    return bytes(out)


def encode_vocabulary(words: Sequence[str], surfaces: Sequence[str]) -> bytes:
    """``words`` and ``surfaces`` are indexed by public id; the first five are the special ids."""
    keys = [_encode_chars(w, False) for w in words[SPECIAL_COUNT:]]
    if any(a >= b for a, b in zip(keys, keys[1:])):
        raise ValueError("vocabulary words must be unique and in code point order")
    pool = bytearray()
    block_offsets: List[int] = []
    previous = b""
    for i, key in enumerate(keys):
        if len(key) > 255:
            raise ValueError("word too long")
        if i % BLOCK_SIZE == 0:
            block_offsets.append(len(pool))
            pool.append(len(key))
            pool += key
        else:
            shared = 0
            limit = min(len(key), len(previous))
            while shared < limit and key[shared] == previous[shared]:
                shared += 1
            pool.append(shared)
            pool.append(len(key) - shared)
            pool += key[shared:]
        previous = key
    form_ids: List[int] = []
    form_offsets: List[int] = []
    forms = bytearray()
    for public in range(SPECIAL_COUNT, len(words)):
        if surfaces[public] != words[public]:
            encoded = _encode_chars(surfaces[public], True)
            form_ids.append(public)
            form_offsets.append(len(forms))
            forms.append(len(encoded))
            forms += encoded
    header = struct.pack("<5I", len(keys), BLOCK_SIZE, len(block_offsets), len(pool), len(form_ids))
    return (
        header
        + struct.pack("<%dI" % len(block_offsets), *block_offsets)
        + bytes(pool)
        + _column(form_ids, 3)
        + struct.pack("<%dI" % len(form_offsets), *form_offsets)
        + bytes(forms)
    )


def encode_top_unigrams(model, limit: int = 512) -> bytes:
    probs = model.probs[1]
    ranked = sorted(range(SPECIAL_COUNT, model.vocab_size), key=lambda w: (-probs[w], w))[:limit]
    return struct.pack("<I", len(ranked)) + _column(ranked, 3)


def write_model(
    model,
    words: Sequence[str],
    surfaces: Sequence[str],
    char_table: Optional[bytes] = None,
    char_order: int = 0,
    layout: int = LAYOUT_COLUMNS,
    prob_bits: int = 8,
    bow_bits: int = 8,
    meta: Optional[Dict[str, object]] = None,
    mixture_weight: Optional[float] = None,
    levels: int = 256,
) -> bytes:
    """The complete file as bytes."""
    if len(words) != model.vocab_size:
        raise ValueError("vocabulary size does not match the model")
    if mixture_weight is not None and not (mixture_weight > 0.0 and math.isfinite(mixture_weight)):
        raise ValueError("the mixture weight must be a positive number")
    sections: List[Tuple[bytes, bytes]] = [
        (b"VOCB", encode_vocabulary(words, surfaces)),
        (b"NGRM", encode_table(model, layout, prob_bits, bow_bits, levels)),
        (b"TOPU", encode_top_unigrams(model)),
    ]
    if char_table is not None:
        sections.append((b"CHRM", char_table))
    sections.append((b"META", json.dumps(meta or {}, ensure_ascii=False, sort_keys=True).encode("utf-8")))
    if mixture_weight is not None:
        sections.append((b"MIXW", struct.pack("<f", mixture_weight)))
    return _seal(sections, layout, model.order, model.vocab_size, char_order if char_table is not None else 0)


def _seal(sections: Sequence[Tuple[bytes, bytes]], layout: int, order: int, vocab_size: int, char_order: int) -> bytes:
    offset = HEADER_LEN + 12 * len(sections)
    table = b""
    payload = b""
    for tag, blob in sections:
        table += tag + struct.pack("<II", offset, len(blob))
        payload += blob
        offset += len(blob)
    tail = struct.pack("<IB3xI", vocab_size, char_order, len(sections))
    body = tail + table + payload
    head = MAGIC + struct.pack("<HBBI", VERSION, layout, order, offset)
    crc = zlib.crc32(body) & 0xFFFFFFFF
    return head + struct.pack("<I", crc) + body


def with_mixture_weight(data: bytes, weight: float) -> bytes:
    """The same model file with its mixture weight set to ``weight`` (nothing else changes)."""
    if not (weight > 0.0 and math.isfinite(weight)):
        raise ValueError("the mixture weight must be a positive number")
    reader = AklmModel(data)
    sections = [(tag, data[offset : offset + size]) for tag, (offset, size) in reader.section_list if tag != b"MIXW"]
    sections.append((b"MIXW", struct.pack("<f", weight)))
    return _seal(sections, reader.table.layout, reader.order, reader.vocab_size, reader.char_order)


# --------------------------------------------------------------------------------------------
# Reference reader (the Kotlin reader follows the same steps)
# --------------------------------------------------------------------------------------------


class Table:
    """An n-gram table read in place from ``data`` at ``base``."""

    def __init__(self, data: bytes, base: int, length: int) -> None:
        if length < TABLE_HEADER_LEN:
            raise FormatError("n-gram table too short")
        self.data = data
        self.base = base
        self.order, self.layout = data[base], data[base + 1]
        if not 1 <= self.order <= MAX_ORDER or self.layout not in (LAYOUT_COLUMNS, LAYOUT_BITS):
            raise FormatError("bad n-gram table header")
        self.symbols = struct.unpack_from("<I", data, base + 4)[0]
        self.count = [0] * (MAX_ORDER + 2)
        self.widths: List[Tuple[int, int, int, int]] = [(0, 0, 0, 0)] * (MAX_ORDER + 1)
        self.offsets: List[Tuple[int, int, int, int]] = [(0, 0, 0, 0)] * (MAX_ORDER + 1)
        self.prob_tables: List[Sequence[float]] = [()] * (MAX_ORDER + 1)
        self.bow_tables: List[Sequence[float]] = [()] * (MAX_ORDER + 1)
        for k in range(1, self.order + 1):
            fields = struct.unpack_from("<I4B6I", data, base + 8 + 32 * (k - 1))
            self.count[k] = fields[0]
            self.widths[k] = fields[1:5]
            self.offsets[k] = tuple(base + f if f else 0 for f in fields[5:9])  # type: ignore[assignment]
            prob_bits = fields[2] * 8 if self.layout == LAYOUT_COLUMNS else fields[2]
            bow_bits = fields[3] * 8 if self.layout == LAYOUT_COLUMNS else fields[3]
            self.prob_tables[k] = self._decode_table(base + fields[9], prob_bits)
            if k < self.order:
                self.bow_tables[k] = self._decode_table(base + fields[10], bow_bits)
        if self.count[1] != self.symbols:
            raise FormatError("order-1 count does not match the symbol count")
        end = base + length
        for k in range(1, self.order + 1):
            if self._data_end(k) > end:
                raise FormatError("n-gram table runs past its section")

    def _decode_table(self, offset: int, bits: int) -> Sequence[float]:
        if bits == 8:
            return struct.unpack_from("<256f", self.data, offset)
        if bits == 16:
            return struct.unpack_from("<2f", self.data, offset)
        raise FormatError("bad code width")

    def _data_end(self, k: int) -> int:
        word_w, prob_w, bow_w, begin_w = self.widths[k]
        count = self.count[k]
        if self.layout == LAYOUT_BITS:
            rows = count + 1 if k < self.order else count
            return self.offsets[k][0] + (rows * (word_w + prob_w + bow_w + begin_w) + 7) // 8 + 8
        ends = [self.offsets[k][1] + count * prob_w]
        if k >= 2:
            ends.append(self.offsets[k][0] + count * word_w)
        if k < self.order:
            ends.append(self.offsets[k][2] + count * bow_w)
            ends.append(self.offsets[k][3] + (count + 1) * begin_w)
        return max(ends)

    def _field(self, k: int, index: int, which: int) -> int:
        widths = self.widths[k]
        if self.layout == LAYOUT_COLUMNS:
            width = widths[which]
            start = self.offsets[k][which] + index * width
            return int.from_bytes(self.data[start : start + width], "little")
        row_bits = sum(widths)
        bit = index * row_bits + sum(widths[:which])
        start = self.offsets[k][0] + (bit >> 3)
        chunk = int.from_bytes(self.data[start : start + 8], "little")
        return (chunk >> (bit & 7)) & ((1 << widths[which]) - 1)

    def word(self, k: int, index: int) -> int:
        return self._field(k, index, 0)

    def log_prob_at(self, k: int, index: int) -> float:
        code = self._field(k, index, 1)
        table = self.prob_tables[k]
        return table[code] if len(table) == 256 else table[0] + code * table[1]

    def log_bow_at(self, k: int, index: int) -> float:
        code = self._field(k, index, 2)
        table = self.bow_tables[k]
        return table[code] if len(table) == 256 else table[0] + code * table[1]

    def begin(self, k: int, index: int) -> int:
        return self._field(k, index, 3)

    def find_child(self, k: int, parent: int, word: int) -> int:
        """Entry of order k with last word ``word`` under entry ``parent`` of order k - 1, or -1."""
        low = self.begin(k - 1, parent)
        high = self.begin(k - 1, parent + 1) - 1
        while low <= high:
            mid = (low + high) >> 1
            value = self.word(k, mid)
            if value < word:
                low = mid + 1
            elif value > word:
                high = mid - 1
            else:
                return mid
        return -1

    def find_node(self, ids: Sequence[int]) -> int:
        node = ids[0]
        for k in range(2, len(ids) + 1):
            node = self.find_child(k, node, ids[k - 1])
            if node < 0:
                return -1
        return node

    def has_children(self, k: int, node: int) -> bool:
        return k < self.order and self.begin(k, node + 1) > self.begin(k, node)

    def log_prob(self, context: Sequence[int], word: int) -> float:
        """ln P(word | context); context is oldest first, at most ``order - 1`` symbols."""
        if len(context) >= self.order:
            context = context[len(context) - self.order + 1 :]
        backoff = 0.0
        size = len(context)
        for start in range(size):
            node = self.find_node(context[start:])
            if node < 0:
                continue
            k = size - start + 1
            entry = self.find_child(k, node, word)
            if entry >= 0:
                return backoff + self.log_prob_at(k, entry)
            backoff += self.log_bow_at(k - 1, node)
        return backoff + self.log_prob_at(1, word)


class AklmModel:
    """Reference reader of a whole AKLM file. Mirrors ``AksharNgramLanguageModel`` in Kotlin."""

    UNKNOWN = 0
    BOS = 1
    EOS = 2
    NUM = 3
    FOREIGN = 4
    CHAR_UNKNOWN = 0
    CHAR_BEGIN = 1
    CHAR_END = 2
    CHAR_FIRST = 3

    def __init__(self, data: bytes) -> None:
        if len(data) < HEADER_LEN or data[:4] != MAGIC:
            raise FormatError("not an AKLM file")
        version, layout, order, length = struct.unpack_from("<HBBI", data, 4)
        if version != VERSION:
            raise FormatError("unsupported version %d" % version)
        if length != len(data):
            raise FormatError("length field does not match the file")
        if zlib.crc32(data[16:]) & 0xFFFFFFFF != struct.unpack_from("<I", data, 12)[0]:
            raise FormatError("checksum mismatch")
        self.data = data
        self.vocab_size, self.char_order, section_count = struct.unpack_from("<IB3xI", data, 16)
        self.sections: Dict[bytes, Tuple[int, int]] = {}
        self.section_list: List[Tuple[bytes, Tuple[int, int]]] = []
        if HEADER_LEN + 12 * section_count > len(data):
            raise FormatError("bad section table")
        for i in range(section_count):
            tag = data[HEADER_LEN + 12 * i : HEADER_LEN + 12 * i + 4]
            offset, size = struct.unpack_from("<II", data, HEADER_LEN + 12 * i + 4)
            if offset + size > len(data):
                raise FormatError("section runs past the file")
            self.sections[tag] = (offset, size)
            self.section_list.append((tag, (offset, size)))
        self.mixture_weight = 1.0
        if b"MIXW" in self.sections:
            offset, size = self.sections[b"MIXW"]
            if size != 4:
                raise FormatError("bad mixture weight section")
            self.mixture_weight = struct.unpack_from("<f", data, offset)[0]
            if not (self.mixture_weight > 0.0 and math.isfinite(self.mixture_weight)):
                raise FormatError("bad mixture weight")
        for tag in (b"VOCB", b"NGRM", b"TOPU"):
            if tag not in self.sections:
                raise FormatError("missing section " + tag.decode())
        self.table = Table(data, *self.sections[b"NGRM"])
        self.order = self.table.order
        if self.table.symbols != self.vocab_size or self.order != order or self.table.layout != layout:
            raise FormatError("header and n-gram table disagree")
        self.chars: Optional[Table] = None
        if b"CHRM" in self.sections:
            self.chars = Table(data, *self.sections[b"CHRM"])
        meta_offset, meta_size = self.sections.get(b"META", (0, 0))
        self.meta = json.loads(data[meta_offset : meta_offset + meta_size].decode("utf-8")) if meta_size else {}
        base, _ = self.sections[b"VOCB"]
        self._word_count, self._block_size, self._blocks, self._pool_len, self._forms = struct.unpack_from(
            "<5I", data, base
        )
        if self._word_count + SPECIAL_COUNT != self.vocab_size:
            raise FormatError("vocabulary size mismatch")
        self._block_table = base + 20
        self._pool = self._block_table + 4 * self._blocks
        self._form_ids = self._pool + self._pool_len
        self._form_offsets = self._form_ids + 3 * self._forms
        self._form_data = self._form_offsets + 4 * self._forms
        self.start_state = self.pack_state([self.BOS]) if self.order > 1 else 0

    # ---- vocabulary ----

    def _block_keys(self, block: int) -> List[bytes]:
        position = self._pool + struct.unpack_from("<I", self.data, self._block_table + 4 * block)[0]
        count = min(self._block_size, self._word_count - block * self._block_size)
        keys: List[bytes] = []
        previous = b""
        for i in range(count):
            if i == 0:
                size = self.data[position]
                key = self.data[position + 1 : position + 1 + size]
                position += 1 + size
            else:
                shared = self.data[position]
                size = self.data[position + 1]
                key = previous[:shared] + self.data[position + 2 : position + 2 + size]
                position += 2 + size
            keys.append(key)
            previous = key
        return keys

    def word_id(self, word: str) -> int:
        """Id of a normalised word. Digits and ``<num>`` give NUM, Latin words and ``<foreign>``
        FOREIGN, unknown words 0. Joiners are ignored."""
        if not word:
            return self.UNKNOWN
        first = word[0]
        if not ("\u0900" <= first <= "\u0963" or "\u0971" <= first <= "\u097F" or first in (ZWJ, ZWNJ)):
            if first == "<":
                return self.NUM if word == "<num>" else self.FOREIGN if word == "<foreign>" else self.UNKNOWN
            return self._class_id(word)
        try:
            key = _encode_chars(word, False)
        except ValueError:
            return self.UNKNOWN
        if not key:
            return self.UNKNOWN
        low, high = 0, self._blocks - 1
        while low < high:  # last block whose first key is <= key
            mid = (low + high + 1) >> 1
            position = self._pool + struct.unpack_from("<I", self.data, self._block_table + 4 * mid)[0]
            size = self.data[position]
            if self.data[position + 1 : position + 1 + size] <= key:
                low = mid
            else:
                high = mid - 1
        if self._blocks == 0:
            return self.UNKNOWN
        keys = self._block_keys(low)
        index = bisect_left(keys, key)
        if index < len(keys) and keys[index] == key:
            return SPECIAL_COUNT + low * self._block_size + index
        return self.UNKNOWN

    @staticmethod
    def _class_id(word: str) -> int:
        digits = 0
        letters = 0
        for c in word:
            if "0" <= c <= "9" or "\u0966" <= c <= "\u096F":
                digits += 1
            elif c in ".,:/-" and digits:
                continue
            elif ("A" <= c <= "Z" or "a" <= c <= "z" or "\u00C0" <= c <= "\u024F") and c not in "\u00D7\u00F7":
                letters += 1
            elif c == "'" and letters:
                continue
            else:
                return AklmModel.UNKNOWN
        if digits and not letters:
            return AklmModel.NUM
        if letters and not digits:
            return AklmModel.FOREIGN
        return AklmModel.UNKNOWN

    def word_of(self, public: int) -> Optional[str]:
        if public < SPECIAL_COUNT or public >= self.vocab_size:
            return None
        low, high = 0, self._forms - 1
        while low <= high:
            mid = (low + high) >> 1
            value = int.from_bytes(self.data[self._form_ids + 3 * mid : self._form_ids + 3 * mid + 3], "little")
            if value < public:
                low = mid + 1
            elif value > public:
                high = mid - 1
            else:
                position = self._form_data + struct.unpack_from("<I", self.data, self._form_offsets + 4 * mid)[0]
                size = self.data[position]
                return self._decode_chars(self.data[position + 1 : position + 1 + size])
        index = public - SPECIAL_COUNT
        return self._decode_chars(self._block_keys(index // self._block_size)[index % self._block_size])

    @staticmethod
    def _decode_chars(encoded: bytes) -> str:
        return "".join(ZWNJ if b == 0x80 else ZWJ if b == 0x81 else chr(0x0900 + b) for b in encoded)

    # ---- states ----

    def unpack_state(self, state: int) -> List[int]:
        ids: List[int] = []
        while state:
            ids.append((state & STATE_MASK) - 1)
            state >>= STATE_BITS
        ids.reverse()
        return ids

    def pack_state(self, ids: Sequence[int]) -> int:
        state = 0
        for public in ids:
            state = (state << STATE_BITS) | (public + 1)
        return state

    def next_state(self, state: int, word: int) -> int:
        """The longest suffix of the history followed by ``word`` that has continuations."""
        ids = self.unpack_state(state) + [word]
        ids = ids[max(0, len(ids) - (self.order - 1)) :] if self.order > 1 else []
        while ids:
            node = self.table.find_node(ids)
            if node >= 0 and self.table.has_children(len(ids), node):
                break
            ids = ids[1:]
        return self.pack_state(ids)

    # ---- scores ----

    def log_prob(self, state: int, word: int) -> float:
        return self.table.log_prob(self.unpack_state(state), word)

    def log_prob_end(self, state: int) -> float:
        return self.log_prob(state, self.EOS)

    def char_log_prob(self, word: str) -> float:
        """ln P(spelling | the word is unknown), end of word included."""
        if self.chars is None:
            return 0.0
        symbols = [self.CHAR_BEGIN]
        for c in word:
            if c == ZWNJ or c == ZWJ:
                continue
            code = ord(c) - 0x0900
            symbol = self.CHAR_FIRST + code if 0 <= code < 0x80 else self.CHAR_UNKNOWN
            symbols.append(symbol if symbol < self.chars.symbols else self.CHAR_UNKNOWN)
        symbols.append(self.CHAR_END)
        total = 0.0
        limit = self.chars.order - 1
        for i in range(1, len(symbols)):
            context = symbols[max(0, i - limit) : i] if limit else []
            total += self.chars.log_prob(context, symbols[i])
        return total

    def unknown_word_log_prob(self, state: int, word: str) -> float:
        return self.log_prob(state, self.UNKNOWN) + self.char_log_prob(word)

    def predict(self, state: int, limit: int) -> List[Tuple[int, float]]:
        """Reference top-``limit`` next words (exhaustive; the Kotlin reader is smarter)."""
        scored = [(self.log_prob(state, w), w) for w in range(SPECIAL_COUNT, self.vocab_size)]
        scored.sort(key=lambda item: (-item[0], item[1]))
        return [(w, score) for score, w in scored[:limit]]
