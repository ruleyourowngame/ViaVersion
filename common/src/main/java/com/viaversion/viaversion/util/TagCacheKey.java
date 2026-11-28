/*
 * This file is part of ViaVersion - https://github.com/ViaVersion/ViaVersion
 * Copyright (C) 2016-2026 ViaVersion and contributors
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <http://www.gnu.org/licenses/>.
 */
package com.viaversion.viaversion.util;

import com.viaversion.nbt.tag.ByteArrayTag;
import com.viaversion.nbt.tag.ByteTag;
import com.viaversion.nbt.tag.CompoundTag;
import com.viaversion.nbt.tag.DoubleTag;
import com.viaversion.nbt.tag.FloatTag;
import com.viaversion.nbt.tag.IntArrayTag;
import com.viaversion.nbt.tag.IntTag;
import com.viaversion.nbt.tag.ListTag;
import com.viaversion.nbt.tag.LongArrayTag;
import com.viaversion.nbt.tag.LongTag;
import com.viaversion.nbt.tag.MixedListTag;
import com.viaversion.nbt.tag.ShortTag;
import com.viaversion.nbt.tag.StringTag;
import com.viaversion.nbt.tag.Tag;
import java.util.Arrays;
import java.util.Map;
import org.checkerframework.checker.nullness.qual.Nullable;

/**
 * Arch: a cache key that identifies a tag exactly, for caching conversions of text component tags.
 * <p>
 * The tag is encoded as its tag classes, entry order, names and values, with floating point values as raw bits.
 * Two tags have equal keys only if they are the same tree of the same tag classes, so a conversion of one is a
 * conversion of the other. Tag {@code equals} is not enough: it ignores compound order, which hover event NBT keeps.
 * <p>
 * Encoding into this thread's {@link #probe(Tag) probe} allocates nothing; only keys that are stored are copied.
 */
final class TagCacheKey {
    /** Larger tags (books, big hover events) are rare and not worth holding. */
    static final int MAX_BYTES = 16 * 1024;
    private static final ThreadLocal<TagCacheKey> PROBE = ThreadLocal.withInitial(() -> new TagCacheKey(new byte[256], 0, 0));

    // Tag class markers
    private static final byte END = 0, BYTE = 1, SHORT = 2, INT = 3, LONG = 4, FLOAT = 5, DOUBLE = 6, BYTE_ARRAY = 7,
        STRING = 8, LIST = 9, COMPOUND = 10, INT_ARRAY = 11, LONG_ARRAY = 12, MIXED_LIST = 13, NULL = 14;

    private byte[] bytes;
    private int length;
    private int hash;

    private TagCacheKey(final byte[] bytes, final int length, final int hash) {
        this.bytes = bytes;
        this.length = length;
        this.hash = hash;
    }

    /**
     * Encodes the tag into this thread's reusable probe key, or returns null if the tag holds a tag class this key
     * does not know or encodes to more than {@link #MAX_BYTES}. The probe is only valid until the next call on this
     * thread; store {@link #copy()} instead.
     */
    static @Nullable TagCacheKey probe(final Tag tag) {
        final TagCacheKey key = PROBE.get();
        key.length = 0;
        if (!key.write(tag, 0)) {
            return null;
        }
        key.hash = hash(key.bytes, key.length);
        return key;
    }

    TagCacheKey copy() {
        return new TagCacheKey(Arrays.copyOf(bytes, length), length, hash);
    }

    private boolean write(final @Nullable Tag tag, final int depth) {
        if (depth > 512) {
            return false;
        }
        if (tag == null) {
            return putByte(NULL);
        }

        // Exact classes only: anything else might convert differently from what its encoding looks like
        final Class<?> type = tag.getClass();
        if (type == StringTag.class) {
            return putByte(STRING) && putString(((StringTag) tag).getValue());
        } else if (type == CompoundTag.class) {
            if (!putByte(COMPOUND)) return false;
            for (final Map.Entry<String, Tag> entry : ((CompoundTag) tag).getValue().entrySet()) {
                if (!putByte(END + 1) || !putString(entry.getKey()) || !write(entry.getValue(), depth + 1)) {
                    return false;
                }
            }
            return putByte(END);
        } else if (type == ListTag.class || type == MixedListTag.class) {
            final ListTag<?> list = (ListTag<?>) tag;
            final Class<?> elementType = list.getElementType();
            if (!putByte(type == ListTag.class ? LIST : MIXED_LIST) || !putString(elementType != null ? elementType.getName() : "")
                || !putInt(list.size())) {
                return false;
            }
            for (int i = 0, size = list.size(); i < size; i++) {
                if (!write(list.get(i), depth + 1)) {
                    return false;
                }
            }
            return true;
        } else if (type == ByteTag.class) {
            return putByte(BYTE) && putByte(((ByteTag) tag).asByte());
        } else if (type == ShortTag.class) {
            return putByte(SHORT) && putInt(((ShortTag) tag).asShort());
        } else if (type == IntTag.class) {
            return putByte(INT) && putInt(((IntTag) tag).asInt());
        } else if (type == LongTag.class) {
            return putByte(LONG) && putLong(((LongTag) tag).asLong());
        } else if (type == FloatTag.class) {
            return putByte(FLOAT) && putInt(Float.floatToRawIntBits(((FloatTag) tag).asFloat()));
        } else if (type == DoubleTag.class) {
            return putByte(DOUBLE) && putLong(Double.doubleToRawLongBits(((DoubleTag) tag).asDouble()));
        } else if (type == ByteArrayTag.class) {
            final byte[] value = ((ByteArrayTag) tag).getValue();
            if (!putByte(BYTE_ARRAY) || !putInt(value.length)) return false;
            for (final byte b : value) {
                if (!putByte(b)) return false;
            }
            return true;
        } else if (type == IntArrayTag.class) {
            final int[] value = ((IntArrayTag) tag).getValue();
            if (!putByte(INT_ARRAY) || !putInt(value.length)) return false;
            for (final int i : value) {
                if (!putInt(i)) return false;
            }
            return true;
        } else if (type == LongArrayTag.class) {
            final long[] value = ((LongArrayTag) tag).getValue();
            if (!putByte(LONG_ARRAY) || !putInt(value.length)) return false;
            for (final long l : value) {
                if (!putLong(l)) return false;
            }
            return true;
        }
        return false;
    }

    private boolean putString(final String value) {
        final int length = value.length();
        if (!putInt(length)) return false;
        for (int i = 0; i < length; i++) {
            final char c = value.charAt(i);
            if (!putByte((byte) (c >>> 8)) || !putByte((byte) c)) return false;
        }
        return true;
    }

    private boolean putLong(final long value) {
        return putInt((int) (value >>> 32)) && putInt((int) value);
    }

    private boolean putInt(final int value) {
        return putByte((byte) (value >>> 24)) && putByte((byte) (value >>> 16)) && putByte((byte) (value >>> 8)) && putByte((byte) value);
    }

    private boolean putByte(final int value) {
        if (length == bytes.length) {
            if (length >= MAX_BYTES) {
                return false;
            }
            bytes = Arrays.copyOf(bytes, Math.min(MAX_BYTES, length * 2));
        }
        bytes[length++] = (byte) value;
        return true;
    }

    private static int hash(final byte[] bytes, final int length) {
        int hash = 1;
        for (int i = 0; i < length; i++) {
            hash = 31 * hash + bytes[i];
        }
        return hash;
    }

    @Override
    public boolean equals(final Object o) {
        if (this == o) return true;
        if (!(o instanceof final TagCacheKey other)) return false;
        return hash == other.hash && Arrays.equals(bytes, 0, length, other.bytes, 0, other.length);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
