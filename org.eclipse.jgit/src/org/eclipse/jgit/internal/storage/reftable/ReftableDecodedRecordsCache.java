/*
 * Copyright (C) 2026, Google LLC and others
 *
 * This program and the accompanying materials are made available under the
 * terms of the Eclipse Distribution License v. 1.0 which is available at
 * https://www.eclipse.org/org/documents/edl-v10.php.
 *
 * SPDX-License-Identifier: BSD-3-Clause
 */

package org.eclipse.jgit.internal.storage.reftable;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.eclipse.jgit.internal.storage.reftable.RefCursor.keyAfterPrefix;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.eclipse.jgit.lib.Ref;

// Cached ref records include tombstones and unresolved symbolic refs.
final class ReftableDecodedRecordsCache {
	private final List<Ref> records;

	// Keys and decoded records have matching indexes in table order.
	private final byte[][] refNameKeys;

	static ReftableDecodedRecordsCache load(ReftableReader table)
			throws IOException {
		List<Ref> refs = new ArrayList<>();
		List<byte[]> refNameKeys = new ArrayList<>();
		try (ReftableReader.RefCursorImpl rc = table.scanAllRefs(true)) {
			while (rc.next()) {
				refs.add(rc.getRef());
				refNameKeys.add(rc.block.copyRefName());
			}
		}
		return new ReftableDecodedRecordsCache(refs, refNameKeys);
	}

	private ReftableDecodedRecordsCache(List<Ref> records,
			List<byte[]> refNameKeys) {
		this.records = List.copyOf(records);
		this.refNameKeys = refNameKeys.toArray(byte[][]::new);
	}

	private int lowerBound(byte[] key) {
		int low = 0;
		int high = records.size();
		while (low < high) {
			int mid = (low + high) >>> 1;
			if (Arrays.compareUnsigned(refNameKeys[mid], key) < 0) {
				low = mid + 1;
			} else {
				high = mid;
			}
		}
		return low;
	}

	RefCursor allRefs(Reftable table) {
		return new CachedRefCursor(table, null, false);
	}

	RefCursor seekRef(Reftable table, String name) {
		return new CachedRefCursor(table, name, false);
	}

	RefCursor seekRefsWithPrefix(Reftable table, String prefix) {
		return prefix.isEmpty() ? allRefs(table)
				: new CachedRefCursor(table, prefix, true);
	}

	private class CachedRefCursor extends RefCursor {
		private final Reftable table;

		private final byte[] matchKey;

		private final boolean prefix;

		private int next;

		private Ref ref;

		CachedRefCursor(Reftable table, String match, boolean prefix) {
			this.table = table;
			this.prefix = prefix;
			matchKey = match != null ? match.getBytes(UTF_8) : null;
			if (matchKey != null) {
				next = lowerBound(matchKey);
			}
		}

		@Override
		public boolean next() {
			while (next < records.size()) {
				byte[] key = refNameKeys[next];
				ref = records.get(next++);
				if (matchKey != null) {
					boolean matches = prefix
							? key.length >= matchKey.length
									&& Arrays.equals(key, 0, matchKey.length,
											matchKey, 0, matchKey.length)
							: Arrays.equals(key, matchKey);
					if (!matches) {
						next = records.size();
						return false;
					}
				}
				if (table.includeDeletes || !wasDeleted()) {
					return true;
				}
			}
			return false;
		}

		@Override
		public void seekPastPrefix(String prefixName) {
			next = lowerBound(keyAfterPrefix(prefixName));
		}

		@Override
		public Ref getRef() {
			return ref;
		}

		@Override
		public void close() {
		}
	}
}
