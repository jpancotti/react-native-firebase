import { describe, expect, it, jest } from '@jest/globals';

import FirestorePath from '../lib/FirestorePath';
import { Query as QueryImplementation } from '../lib/FirestoreQuery';
import FirestoreQueryModifiers from '../lib/FirestoreQueryModifiers';
import FirestoreQuerySnapshot, {
  QUERY_SNAPSHOT_FORMAT,
  type QuerySnapshotNativeData,
} from '../lib/FirestoreQuerySnapshot';
import type { Query } from '../lib/FirestoreQuery';
import type { DocumentData, FirestoreDataConverter } from '../lib/types/firestore';
import { getTypeMapInt } from '../lib/utils/typemap';
import type { FirestoreInternal } from '../lib/types/internal';

const firestore = {
  _settings: { ignoreUndefinedProperties: false },
} as unknown as FirestoreInternal;
const query = {} as Query;

function nativeDocument(
  id: string,
  metadata: [boolean, boolean] = [false, false],
): QuerySnapshotNativeData['documents'][0] {
  return {
    path: `items/${id}`,
    exists: true,
    metadata,
    data: { name: getTypeMapInt('string', id) },
  };
}

function changesOf(
  nativeData: QuerySnapshotNativeData,
  options?: { includeMetadataChanges?: boolean },
  converter: FirestoreDataConverter<DocumentData, DocumentData> | null = null,
): unknown[] {
  const snapshot = new FirestoreQuerySnapshot(firestore, query, nativeData, converter);
  return snapshot
    .docChanges(options)
    .map(change => [
      change.type,
      change.doc.id,
      change.doc.data(),
      change.oldIndex,
      change.newIndex,
    ]);
}

describe('QuerySnapshot.docChanges()', function () {
  it('takes an added or modified document from `documents` by `di` even when `di` differs from `ni`', function () {
    // Mirrors a single snapshot where `a` is added at intermediate index 0 and `b` is modified to
    // sort ahead of `a`: both have `ni: 0`, while `documents` is `[b, a]` (`di: 0` vs `di: 1`).
    expect(
      changesOf({
        source: 'listener',
        excludesMetadataChanges: true,
        metadata: [false, false],
        documents: [nativeDocument('b'), nativeDocument('a')],
        changes: [
          { type: 'r', doc: nativeDocument('c'), ni: -1, oi: 1, isMetadataChange: false },
          { type: 'a', di: 1, ni: 0, oi: -1, isMetadataChange: false },
          { type: 'm', di: 0, ni: 0, oi: 1, isMetadataChange: false },
        ],
      }),
    ).toEqual([
      ['removed', 'c', { name: 'c' }, 1, -1],
      ['added', 'a', { name: 'a' }, -1, 0],
      ['modified', 'b', { name: 'b' }, 1, 0],
    ]);
  });

  it('resolves indexed metadata-only changes when includeMetadataChanges is true', function () {
    const nativeData: QuerySnapshotNativeData = {
      source: 'listener',
      excludesMetadataChanges: false,
      metadata: [false, false],
      documents: [nativeDocument('a', [false, false])],
      changes: [{ type: 'm', di: 0, ni: 0, oi: 0, isMetadataChange: true }],
    };

    expect(changesOf(nativeData)).toEqual([]);
    expect(changesOf(nativeData, { includeMetadataChanges: true })).toEqual([
      ['modified', 'a', { name: 'a' }, 0, 0],
    ]);
  });

  it('applies a FirestoreDataConverter to indexed change documents', function () {
    const converter: FirestoreDataConverter<DocumentData, DocumentData> = {
      toFirestore: value => value,
      fromFirestore: snapshot => ({ upper: String(snapshot.data()?.name).toUpperCase() }),
    };

    expect(
      changesOf(
        {
          source: 'get',
          excludesMetadataChanges: true,
          metadata: [false, false],
          documents: [nativeDocument('a')],
          changes: [{ type: 'a', di: 0, ni: 0, oi: -1, isMetadataChange: false }],
        },
        undefined,
        converter,
      ),
    ).toEqual([['added', 'a', { upper: 'A' }, -1, 0]]);
  });

  it('reads a change that carries its own document', function () {
    expect(
      changesOf({
        source: 'get',
        excludesMetadataChanges: true,
        metadata: [false, false],
        documents: [nativeDocument('a'), nativeDocument('b')],
        changes: [
          { type: 'a', doc: nativeDocument('a'), ni: 0, oi: -1, isMetadataChange: false },
          { type: 'm', doc: nativeDocument('b'), di: 0, ni: 1, oi: 1, isMetadataChange: false },
        ],
      }),
    ).toEqual([
      ['added', 'a', { name: 'a' }, -1, 0],
      ['modified', 'b', { name: 'b' }, 1, 1],
    ]);
  });
});

// Every value type the native serializers send, with strings JSON has to escape.
function typedDocument(id: string): QuerySnapshotNativeData['documents'][0] {
  return {
    path: `items/${id}`,
    exists: true,
    metadata: [true, false],
    data: {
      name: getTypeMapInt('string', `"${id}" \\ \n \u0001 \u2028 ✓ 🚗`),
      empty: getTypeMapInt('stringEmpty'),
      count: getTypeMapInt('double', 12),
      ratio: getTypeMapInt('double', 0.1),
      large: getTypeMapInt('double', 2 ** 53 + 2),
      tiny: getTypeMapInt('double', 5e-324),
      notANumber: getTypeMapInt('nan'),
      negativeInfinity: getTypeMapInt('-infinity'),
      flag: getTypeMapInt('booleanTrue'),
      nothing: getTypeMapInt('null'),
      at: getTypeMapInt('timestamp', [1700000000, 123000000]),
      where: getTypeMapInt('geopoint', [37.7749, -122.4194]),
      bytes: getTypeMapInt('blob', 'AAEC/w=='),
      embedding: getTypeMapInt('vector', [1, 2.5]),
      list: getTypeMapInt('array', [getTypeMapInt('booleanFalse'), getTypeMapInt('double', -3)]),
      nested: getTypeMapInt('object', { inner: getTypeMapInt('string', id) }),
    },
  };
}

const typedSnapshot: QuerySnapshotNativeData = {
  source: 'get',
  excludesMetadataChanges: true,
  metadata: [true, false],
  documents: [typedDocument('b'), typedDocument('a')],
  changes: [
    { type: 'r', doc: typedDocument('c'), ni: -1, oi: 1, isMetadataChange: false },
    { type: 'a', di: 1, ni: 0, oi: -1, isMetadataChange: false },
    { type: 'm', di: 0, ni: 0, oi: 1, isMetadataChange: false },
  ],
};

function contentsOf(snapshot: FirestoreQuerySnapshot): unknown {
  return {
    docs: snapshot.docs.map(doc => [doc.id, doc.data(), doc.metadata.fromCache]),
    changes: snapshot
      .docChanges()
      .map(change => [
        change.type,
        change.doc.id,
        change.doc.data(),
        change.oldIndex,
        change.newIndex,
      ]),
    fromCache: snapshot.metadata.fromCache,
    hasPendingWrites: snapshot.metadata.hasPendingWrites,
  };
}

describe('QuerySnapshot sent as one JSON string', function () {
  it('reads the same documents, changes and metadata as the map payload', function () {
    const fromMaps = new FirestoreQuerySnapshot(firestore, query, typedSnapshot, null);
    const fromJson = new FirestoreQuerySnapshot(
      firestore,
      query,
      { json: JSON.stringify(typedSnapshot) },
      null,
    );

    expect(contentsOf(fromJson)).toEqual(contentsOf(fromMaps));
    expect(fromJson.docs[1]!.data()?.name).toBe('"a" \\ \n \u0001 \u2028 ✓ 🚗');
  });

  it("asks native for the format on get() and keeps the caller's source", async function () {
    const collectionGet = jest.fn(async () => ({ json: JSON.stringify(typedSnapshot) }));
    const nativeFirestore = {
      ...firestore,
      native: { collectionGet },
    } as unknown as FirestoreInternal;
    const itemsQuery = new QueryImplementation(
      nativeFirestore,
      FirestorePath.fromName('items'),
      new FirestoreQueryModifiers(),
    );

    const snapshot = await itemsQuery.get({ source: 'cache' });

    expect(collectionGet).toHaveBeenCalledTimes(1);
    expect((collectionGet.mock.calls[0] as unknown[])[5]).toEqual({
      source: 'cache',
      querySnapshotFormat: QUERY_SNAPSHOT_FORMAT,
    });
    expect(snapshot.docs.map(doc => doc.id)).toEqual(['b', 'a']);
  });
});
