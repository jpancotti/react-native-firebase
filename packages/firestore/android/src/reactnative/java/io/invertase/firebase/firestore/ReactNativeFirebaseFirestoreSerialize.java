package io.invertase.firebase.firestore;

/*
 * Copyright (c) 2016-present Invertase Limited & Contributors
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this library except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 */

import static io.invertase.firebase.common.RCTConvertFirebase.toHashMap;
import static io.invertase.firebase.firestore.ReactNativeFirebaseFirestoreCommon.getServerTimestampBehavior;

import android.util.Base64;
import android.util.Log;
import com.facebook.react.bridge.Arguments;
import com.facebook.react.bridge.ReadableArray;
import com.facebook.react.bridge.ReadableMap;
import com.facebook.react.bridge.ReadableMapKeySetIterator;
import com.facebook.react.bridge.ReadableType;
import com.facebook.react.bridge.WritableArray;
import com.facebook.react.bridge.WritableMap;
import com.google.firebase.Timestamp;
import com.google.firebase.firestore.Blob;
import com.google.firebase.firestore.DocumentChange;
import com.google.firebase.firestore.DocumentReference;
import com.google.firebase.firestore.DocumentSnapshot;
import com.google.firebase.firestore.FieldPath;
import com.google.firebase.firestore.FieldValue;
import com.google.firebase.firestore.FirebaseFirestore;
import com.google.firebase.firestore.GeoPoint;
import com.google.firebase.firestore.MetadataChanges;
import com.google.firebase.firestore.QuerySnapshot;
import com.google.firebase.firestore.SnapshotMetadata;
import com.google.firebase.firestore.VectorValue;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import javax.annotation.Nullable;

// public access for native re-use in brownfield apps
public class ReactNativeFirebaseFirestoreSerialize {
  private static final String TAG = "FirestoreSerialize";

  // Bridge Map
  private static final int INT_NAN = 0;
  private static final int INT_NEGATIVE_INFINITY = 1;
  private static final int INT_POSITIVE_INFINITY = 2;
  private static final int INT_NULL = 3;
  private static final int INT_DOCUMENTID = 4;
  private static final int INT_BOOLEAN_TRUE = 5;
  private static final int INT_BOOLEAN_FALSE = 6;
  private static final int INT_DOUBLE = 7;
  private static final int INT_STRING = 8;
  private static final int INT_STRING_EMPTY = 9;
  private static final int INT_ARRAY = 10;
  private static final int INT_REFERENCE = 11;
  private static final int INT_GEOPOINT = 12;
  private static final int INT_TIMESTAMP = 13;
  private static final int INT_BLOB = 14;
  private static final int INT_FIELDVALUE = 15;
  private static final int INT_OBJECT = 16;
  private static final int INT_INTEGER = 17;
  private static final int INT_NEGATIVE_ZERO = 18;
  private static final int INT_VECTOR = 19;
  private static final int INT_UNKNOWN = -999;

  // Keys
  private static final String TYPE = "type";
  private static final String KEY_DATA = "data";
  private static final String KEY_DATA_ESTIMATE = "dataEstimate";
  private static final String KEY_DATA_PREVIOUS = "dataPrevious";
  private static final String KEY_DATA_NONE = "dataNone";
  private static final String KEY_PATH = "path";
  private static final String KEY_EXISTS = "exists";
  private static final String KEY_META = "metadata";
  private static final String KEY_CHANGES = "changes";
  private static final String KEY_OPTIONS = "options";
  private static final String KEY_DOCUMENTS = "documents";
  private static final String KEY_DOC_CHANGE_TYPE = "type";
  private static final String KEY_DOC_CHANGE_DOCUMENT = "doc";
  // Index in "documents" of an added or modified document; sent instead of KEY_DOC_CHANGE_DOCUMENT.
  private static final String KEY_DOC_CHANGE_DOCUMENT_INDEX = "di";
  private static final String KEY_DOC_CHANGE_NEW_INDEX = "ni";
  private static final String KEY_DOC_CHANGE_OLD_INDEX = "oi";
  private static final String KEY_JSON = "json";

  // The query snapshot format JavaScript asks for, in its get and listener options. JavaScript
  // that does not ask gets FULL, so a native build never sends a format its JavaScript cannot read.
  static final String KEY_QUERY_SNAPSHOT_FORMAT = "querySnapshotFormat";
  // Every change carries its document in full.
  static final int QUERY_SNAPSHOT_FORMAT_FULL = 0;
  // Added and modified changes name their document by its index in "documents" ("di").
  static final int QUERY_SNAPSHOT_FORMAT_INDEXED = 1;
  // INDEXED, sent as one JSON string ("json") instead of nested maps.
  static final int QUERY_SNAPSHOT_FORMAT_JSON = 2;

  // Document Change Types
  private static final String CHANGE_ADDED = "a";
  private static final String CHANGE_MODIFIED = "m";
  private static final String CHANGE_REMOVED = "r";

  /**
   * Convert a DocumentSnapshot instance into a React Native WritableMap
   *
   * @param documentSnapshot DocumentSnapshot
   * @return WritableMap
   */
  static WritableMap snapshotToWritableMap(
      String appName, String databaseId, DocumentSnapshot documentSnapshot) {
    WritableArray metadata = Arguments.createArray();
    WritableMap documentMap = Arguments.createMap();
    SnapshotMetadata snapshotMetadata = documentSnapshot.getMetadata();

    // build metadata array: 0 = fromCache, 1 = hasPendingWrites
    metadata.pushBoolean(snapshotMetadata.isFromCache());
    metadata.pushBoolean(snapshotMetadata.hasPendingWrites());

    documentMap.putArray(KEY_META, metadata);
    documentMap.putString(KEY_PATH, documentSnapshot.getReference().getPath());
    documentMap.putBoolean(KEY_EXISTS, documentSnapshot.exists());

    DocumentSnapshot.ServerTimestampBehavior timestampBehavior =
        getServerTimestampBehavior(appName, databaseId);

    if (documentSnapshot.exists()) {
      Map<String, Object> data = documentSnapshot.getData(timestampBehavior);
      putSnapshotData(documentMap, KEY_DATA, data);

      // The estimate/previous/none variants can only ever differ from `data` while the
      // document has pending writes - once a write is committed, server timestamps are
      // resolved and every behavior returns identical values. Skip the extra (expensive)
      // computations for the common settled-document case; JS falls back to `data` when
      // these keys are absent (see FirestoreDocumentSnapshot#_dataForOptions).
      if (snapshotMetadata.hasPendingWrites()) {
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) {
          putSnapshotData(
              documentMap,
              KEY_DATA_ESTIMATE,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE));
        }
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.PREVIOUS) {
          putSnapshotData(
              documentMap,
              KEY_DATA_PREVIOUS,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.PREVIOUS));
        }
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.NONE) {
          putSnapshotData(
              documentMap,
              KEY_DATA_NONE,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.NONE));
        }
      }
    }

    return documentMap;
  }

  private static void putSnapshotData(
      WritableMap documentMap, String key, @Nullable Map<String, Object> data) {
    if (data != null) {
      documentMap.putMap(key, objectMapToWritable(data));
    }
  }

  /**
   * Convert a Firestore QuerySnapshot instance to a RN serializable WritableMap type map
   *
   * @param querySnapshot QuerySnapshot
   * @return WritableMap
   */
  static WritableMap snapshotToWritableMap(
      String appName,
      String databaseId,
      String source,
      QuerySnapshot querySnapshot,
      @Nullable MetadataChanges metadataChanges) {
    return snapshotToWritableMap(
        appName, databaseId, source, querySnapshot, metadataChanges, QUERY_SNAPSHOT_FORMAT_FULL);
  }

  /** The format named in get or listener options, or FULL when there is none. */
  static int getQuerySnapshotFormat(@Nullable ReadableMap options) {
    if (options == null
        || !options.hasKey(KEY_QUERY_SNAPSHOT_FORMAT)
        || options.getType(KEY_QUERY_SNAPSHOT_FORMAT) != ReadableType.Number) {
      return QUERY_SNAPSHOT_FORMAT_FULL;
    }
    return options.getInt(KEY_QUERY_SNAPSHOT_FORMAT);
  }

  /**
   * Convert a Firestore QuerySnapshot instance to a RN serializable WritableMap in the given
   * format. If the JSON format fails for any reason (including running out of memory), the snapshot
   * is sent as INDEXED maps instead.
   */
  static WritableMap snapshotToWritableMap(
      String appName,
      String databaseId,
      String source,
      QuerySnapshot querySnapshot,
      @Nullable MetadataChanges metadataChanges,
      int format) {
    if (format >= QUERY_SNAPSHOT_FORMAT_JSON) {
      try {
        return querySnapshotToJsonWritableMap(
            appName, databaseId, source, querySnapshot, metadataChanges);
      } catch (Throwable throwable) {
        Log.w(TAG, "Sending query snapshot as maps instead of JSON", throwable);
      }
    }
    return querySnapshotToWritableMap(
        appName,
        databaseId,
        source,
        querySnapshot,
        metadataChanges,
        format >= QUERY_SNAPSHOT_FORMAT_INDEXED);
  }

  private static WritableMap querySnapshotToWritableMap(
      String appName,
      String databaseId,
      String source,
      QuerySnapshot querySnapshot,
      @Nullable MetadataChanges metadataChanges,
      boolean indexChanges) {
    WritableMap writableMap = Arguments.createMap();
    writableMap.putString("source", source);

    WritableArray metadata = Arguments.createArray();
    WritableArray documents = Arguments.createArray();

    SnapshotMetadata snapshotMetadata = querySnapshot.getMetadata();
    List<DocumentSnapshot> documentSnapshots = querySnapshot.getDocuments();

    // set documents. Each is serialized once; when indexing, changes name added and modified ones
    // by index.
    Map<String, Integer> documentIndexByPath =
        indexChanges ? new HashMap<>(documentSnapshots.size()) : null;
    int documentIndex = 0;
    for (DocumentSnapshot documentSnapshot : documentSnapshots) {
      if (documentIndexByPath != null) {
        documentIndexByPath.put(documentSnapshot.getReference().getPath(), documentIndex++);
      }
      documents.pushMap(snapshotToWritableMap(appName, databaseId, documentSnapshot));
    }
    writableMap.putArray(KEY_DOCUMENTS, documents);

    List<DocumentChange> documentChangesList = querySnapshot.getDocumentChanges();

    if (metadataChanges == null || metadataChanges == MetadataChanges.EXCLUDE) {
      // If not listening to metadata changes, send the data back to JS land with a flag
      // indicating the data does not include these changes
      writableMap.putBoolean("excludesMetadataChanges", true);
      writableMap.putArray(
          KEY_CHANGES,
          documentChangesToWritableArray(
              appName, databaseId, documentChangesList, null, documentIndexByPath));
    } else {
      // If listening to metadata changes, get the changes list with document changes array.
      // To indicate whether a document change was because of metadata change, we check whether
      // its in the raw list by document key.
      writableMap.putBoolean("excludesMetadataChanges", false);
      List<DocumentChange> documentMetadataChangesList =
          querySnapshot.getDocumentChanges(MetadataChanges.INCLUDE);
      writableMap.putArray(
          KEY_CHANGES,
          documentChangesToWritableArray(
              appName,
              databaseId,
              documentMetadataChangesList,
              documentChangesList,
              documentIndexByPath));
    }

    // set metadata
    // build metadata array: 0 = fromCache, 1 = hasPendingWrites
    metadata.pushBoolean(snapshotMetadata.isFromCache());
    metadata.pushBoolean(snapshotMetadata.hasPendingWrites());
    writableMap.putArray(KEY_META, metadata);

    return writableMap;
  }

  /**
   * Convert a List of DocumentChange instances into a React Native WritableArray
   *
   * @param documentChanges List<DocumentChange>
   * @return WritableArray
   */
  private static WritableArray documentChangesToWritableArray(
      String appName,
      String databaseId,
      List<DocumentChange> documentChanges,
      @Nullable List<DocumentChange> comparableDocumentChanges,
      @Nullable Map<String, Integer> documentIndexByPath) {
    WritableArray documentChangesWritable = Arguments.createArray();

    boolean checkIfMetadataChange = comparableDocumentChanges != null;

    for (DocumentChange documentChange : documentChanges) {
      boolean isMetadataChange = false;
      if (checkIfMetadataChange) {
        int hashCode = documentChange.hashCode();
        DocumentChange exists = null;
        for (DocumentChange docChange : comparableDocumentChanges) {
          if (docChange.hashCode() == hashCode) {
            exists = docChange;
          }
        }

        // Exists in docChanges with meta, but doesnt exist in docChanges without meta
        if (exists == null) {
          isMetadataChange = true;
        }
      }

      documentChangesWritable.pushMap(
          documentChangeToWritableMap(
              appName, databaseId, documentChange, isMetadataChange, documentIndexByPath));
    }

    return documentChangesWritable;
  }

  /**
   * Convert a DocumentChange instance into a React Native WritableMap
   *
   * @param documentChange DocumentChange
   * @return WritableMap
   */
  private static WritableMap documentChangeToWritableMap(
      String appName,
      String databaseId,
      DocumentChange documentChange,
      boolean isMetadataChange,
      @Nullable Map<String, Integer> documentIndexByPath) {
    WritableMap documentChangeMap = Arguments.createMap();
    documentChangeMap.putBoolean("isMetadataChange", isMetadataChange);

    switch (documentChange.getType()) {
      case ADDED:
        documentChangeMap.putString(KEY_DOC_CHANGE_TYPE, CHANGE_ADDED);
        break;
      case MODIFIED:
        documentChangeMap.putString(KEY_DOC_CHANGE_TYPE, CHANGE_MODIFIED);
        break;
      case REMOVED:
        documentChangeMap.putString(KEY_DOC_CHANGE_TYPE, CHANGE_REMOVED);
        break;
    }

    // An added or modified document is in this snapshot's "documents", so send its index there.
    // A removed document is not, so send it in full.
    DocumentSnapshot changedDocument = documentChange.getDocument();
    Integer documentIndex =
        documentIndexByPath == null || documentChange.getType() == DocumentChange.Type.REMOVED
            ? null
            : documentIndexByPath.get(changedDocument.getReference().getPath());
    if (documentIndex != null) {
      documentChangeMap.putInt(KEY_DOC_CHANGE_DOCUMENT_INDEX, documentIndex);
    } else {
      documentChangeMap.putMap(
          KEY_DOC_CHANGE_DOCUMENT, snapshotToWritableMap(appName, databaseId, changedDocument));
    }

    documentChangeMap.putInt(KEY_DOC_CHANGE_NEW_INDEX, documentChange.getNewIndex());
    documentChangeMap.putInt(KEY_DOC_CHANGE_OLD_INDEX, documentChange.getOldIndex());

    return documentChangeMap;
  }

  /**
   * Converts an Object Map into a React Native WritableMap.
   *
   * @param map Map<String, Object>
   * @return WritableMap
   */
  static WritableMap objectMapToWritable(Map<String, Object> map) {
    WritableMap writableMap = Arguments.createMap();

    for (Map.Entry<String, Object> entry : map.entrySet()) {
      WritableArray typeMap = buildTypeMap(entry.getValue());
      writableMap.putArray(entry.getKey(), typeMap);
    }

    return writableMap;
  }

  /**
   * Converts a Object array into a React Native WritableArray.
   *
   * @param array Object[]
   * @return WritableArray
   */
  private static WritableArray objectArrayToWritable(Object[] array) {
    WritableArray writableArray = Arguments.createArray();

    for (Object item : array) {
      WritableArray typeArray = buildTypeMap(item);
      writableArray.pushArray(typeArray);
    }

    return writableArray;
  }

  /**
   * Write a query snapshot as one JSON string with the same shape and typed values as the INDEXED
   * maps. Building thousands of small maps over JNI costs more than the conversion itself; one
   * string crosses to JavaScript at once and is read there with JSON.parse.
   *
   * @throws IllegalArgumentException for a value JSON cannot carry (a non-finite number in a vector
   *     or geopoint); the caller then sends maps instead.
   */
  private static WritableMap querySnapshotToJsonWritableMap(
      String appName,
      String databaseId,
      String source,
      QuerySnapshot querySnapshot,
      @Nullable MetadataChanges metadataChanges) {
    DocumentSnapshot.ServerTimestampBehavior timestampBehavior =
        getServerTimestampBehavior(appName, databaseId);
    List<DocumentSnapshot> documentSnapshots = querySnapshot.getDocuments();
    int count = documentSnapshots.size();
    Map<String, Integer> documentIndexByPath = new HashMap<>(count);

    StringBuilder json = new StringBuilder((int) Math.min(1 << 26, 4096L + count * 1024L));
    json.append("{\"source\":");
    appendJsonString(json, source);
    json.append(",\"documents\":[");
    for (int i = 0; i < count; i++) {
      if (i > 0) json.append(',');
      DocumentSnapshot documentSnapshot = documentSnapshots.get(i);
      appendDocumentJson(json, documentSnapshot, timestampBehavior);
      documentIndexByPath.put(documentSnapshot.getReference().getPath(), i);
    }
    json.append(']');

    List<DocumentChange> documentChangesList = querySnapshot.getDocumentChanges();
    boolean excludesMetadataChanges =
        metadataChanges == null || metadataChanges == MetadataChanges.EXCLUDE;
    List<DocumentChange> changes =
        excludesMetadataChanges
            ? documentChangesList
            : querySnapshot.getDocumentChanges(MetadataChanges.INCLUDE);
    json.append(",\"excludesMetadataChanges\":").append(excludesMetadataChanges);
    json.append(",\"changes\":[");
    for (int i = 0; i < changes.size(); i++) {
      DocumentChange documentChange = changes.get(i);
      // Same test as documentChangesToWritableArray: a change missing from the list without
      // metadata changes is a metadata change.
      boolean isMetadataChange = false;
      if (!excludesMetadataChanges) {
        int hashCode = documentChange.hashCode();
        boolean exists = false;
        for (DocumentChange docChange : documentChangesList) {
          if (docChange.hashCode() == hashCode) {
            exists = true;
          }
        }
        isMetadataChange = !exists;
      }
      if (i > 0) json.append(',');
      json.append("{\"isMetadataChange\":").append(isMetadataChange);
      json.append(",\"type\":");
      switch (documentChange.getType()) {
        case ADDED:
          appendJsonString(json, CHANGE_ADDED);
          break;
        case MODIFIED:
          appendJsonString(json, CHANGE_MODIFIED);
          break;
        case REMOVED:
          appendJsonString(json, CHANGE_REMOVED);
          break;
      }
      // An added or modified document is in "documents", so send its index there. A removed
      // document is not, so send it in full.
      DocumentSnapshot changedDocument = documentChange.getDocument();
      Integer documentIndex =
          documentChange.getType() == DocumentChange.Type.REMOVED
              ? null
              : documentIndexByPath.get(changedDocument.getReference().getPath());
      if (documentIndex != null) {
        json.append(",\"").append(KEY_DOC_CHANGE_DOCUMENT_INDEX).append("\":");
        json.append(documentIndex.intValue());
      } else {
        json.append(",\"").append(KEY_DOC_CHANGE_DOCUMENT).append("\":");
        appendDocumentJson(json, changedDocument, timestampBehavior);
      }
      json.append(",\"").append(KEY_DOC_CHANGE_NEW_INDEX).append("\":");
      json.append(documentChange.getNewIndex());
      json.append(",\"").append(KEY_DOC_CHANGE_OLD_INDEX).append("\":");
      json.append(documentChange.getOldIndex());
      json.append('}');
    }
    json.append(']');

    // build metadata array: 0 = fromCache, 1 = hasPendingWrites
    SnapshotMetadata snapshotMetadata = querySnapshot.getMetadata();
    json.append(",\"").append(KEY_META).append("\":[");
    json.append(snapshotMetadata.isFromCache()).append(',');
    json.append(snapshotMetadata.hasPendingWrites()).append("]}");

    WritableMap writableMap = Arguments.createMap();
    writableMap.putString(KEY_JSON, json.toString());
    return writableMap;
  }

  /** The JSON form of snapshotToWritableMap(appName, databaseId, documentSnapshot). */
  private static void appendDocumentJson(
      StringBuilder json,
      DocumentSnapshot documentSnapshot,
      DocumentSnapshot.ServerTimestampBehavior timestampBehavior) {
    SnapshotMetadata snapshotMetadata = documentSnapshot.getMetadata();
    json.append("{\"").append(KEY_META).append("\":[");
    json.append(snapshotMetadata.isFromCache()).append(',');
    json.append(snapshotMetadata.hasPendingWrites()).append(']');
    json.append(",\"").append(KEY_PATH).append("\":");
    appendJsonString(json, documentSnapshot.getReference().getPath());
    json.append(",\"").append(KEY_EXISTS).append("\":").append(documentSnapshot.exists());
    if (documentSnapshot.exists()) {
      appendDataJson(json, KEY_DATA, documentSnapshot.getData(timestampBehavior));
      // As in snapshotToWritableMap: the variants only differ while writes are pending.
      if (snapshotMetadata.hasPendingWrites()) {
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.ESTIMATE) {
          appendDataJson(
              json,
              KEY_DATA_ESTIMATE,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.ESTIMATE));
        }
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.PREVIOUS) {
          appendDataJson(
              json,
              KEY_DATA_PREVIOUS,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.PREVIOUS));
        }
        if (timestampBehavior != DocumentSnapshot.ServerTimestampBehavior.NONE) {
          appendDataJson(
              json,
              KEY_DATA_NONE,
              documentSnapshot.getData(DocumentSnapshot.ServerTimestampBehavior.NONE));
        }
      }
    }
    json.append('}');
  }

  private static void appendDataJson(
      StringBuilder json, String key, @Nullable Map<String, Object> data) {
    if (data != null) {
      json.append(',');
      appendJsonString(json, key);
      json.append(':');
      appendObjectMapJson(json, data);
    }
  }

  private static void appendObjectMapJson(StringBuilder json, Map<String, Object> map) {
    json.append('{');
    boolean first = true;
    for (Map.Entry<String, Object> entry : map.entrySet()) {
      if (!first) json.append(',');
      first = false;
      appendJsonString(json, entry.getKey());
      json.append(':');
      appendTypedValueJson(json, entry.getValue());
    }
    json.append('}');
  }

  /** The JSON form of buildTypeMap(value). */
  @SuppressWarnings("unchecked")
  private static void appendTypedValueJson(StringBuilder json, @Nullable Object value) {
    json.append('[');
    if (value == null) {
      json.append(INT_NULL);
    } else if (value instanceof Boolean) {
      json.append((Boolean) value ? INT_BOOLEAN_TRUE : INT_BOOLEAN_FALSE);
    } else if (value instanceof Double) {
      double doubleValue = (Double) value;
      if (doubleValue == Double.NEGATIVE_INFINITY) {
        json.append(INT_NEGATIVE_INFINITY);
      } else if (doubleValue == Double.POSITIVE_INFINITY) {
        json.append(INT_POSITIVE_INFINITY);
      } else if (Double.isNaN(doubleValue)) {
        json.append(INT_NAN);
      } else {
        json.append(INT_DOUBLE).append(',');
        appendNumberJson(json, doubleValue);
      }
    } else if (value instanceof Integer || value instanceof Long || value instanceof Float) {
      json.append(INT_DOUBLE).append(',');
      appendNumberJson(json, ((Number) value).doubleValue());
    } else if (value instanceof String) {
      String stringValue = (String) value;
      if (stringValue.isEmpty()) {
        json.append(INT_STRING_EMPTY);
      } else {
        json.append(INT_STRING).append(',');
        appendJsonString(json, stringValue);
      }
    } else if (value instanceof Map) {
      json.append(INT_OBJECT).append(',');
      appendObjectMapJson(json, (Map<String, Object>) value);
    } else if (value instanceof List) {
      json.append(INT_ARRAY).append(",[");
      boolean first = true;
      for (Object item : (List<Object>) value) {
        if (!first) json.append(',');
        first = false;
        appendTypedValueJson(json, item);
      }
      json.append(']');
    } else if (value instanceof DocumentReference) {
      json.append(INT_REFERENCE).append(',');
      appendJsonString(json, ((DocumentReference) value).getPath());
    } else if (value instanceof Timestamp) {
      Timestamp timestamp = (Timestamp) value;
      json.append(INT_TIMESTAMP).append(",[");
      json.append(timestamp.getSeconds()).append(',').append(timestamp.getNanoseconds());
      json.append(']');
    } else if (value instanceof GeoPoint) {
      GeoPoint geoPoint = (GeoPoint) value;
      json.append(INT_GEOPOINT).append(",[");
      appendNumberJson(json, geoPoint.getLatitude());
      json.append(',');
      appendNumberJson(json, geoPoint.getLongitude());
      json.append(']');
    } else if (value instanceof Blob) {
      json.append(INT_BLOB).append(',');
      appendJsonString(json, Base64.encodeToString(((Blob) value).toBytes(), Base64.NO_WRAP));
    } else if (value instanceof VectorValue) {
      json.append(INT_VECTOR).append(",[");
      double[] vector = ((VectorValue) value).toArray();
      for (int i = 0; i < vector.length; i++) {
        if (i > 0) json.append(',');
        appendNumberJson(json, vector[i]);
      }
      json.append(']');
    } else {
      Log.w(TAG, "Unknown object of type " + value.getClass());
      json.append(INT_UNKNOWN);
    }
    json.append(']');
  }

  /** A finite double that JSON.parse reads back as the same double. */
  private static void appendNumberJson(StringBuilder json, double value) {
    if (Double.isNaN(value) || Double.isInfinite(value)) {
      throw new IllegalArgumentException("JSON cannot carry " + value);
    }
    if (value == 0 && 1 / value < 0) {
      json.append("-0.0");
    } else if (value == Math.rint(value) && Math.abs(value) < 1e15) {
      json.append((long) value);
    } else {
      // Double.toString gives enough digits to identify the double, in a form JSON accepts.
      json.append(value);
    }
  }

  private static void appendJsonString(StringBuilder json, String value) {
    json.append('"');
    int length = value.length();
    int start = 0;
    for (int i = 0; i < length; i++) {
      char c = value.charAt(i);
      if (c == '"' || c == '\\' || c < 0x20) {
        json.append(value, start, i);
        if (c == '"') {
          json.append("\\\"");
        } else if (c == '\\') {
          json.append("\\\\");
        } else {
          json.append("\\u00");
          json.append(Character.forDigit(c >> 4, 16));
          json.append(Character.forDigit(c & 0xF, 16));
        }
        start = i + 1;
      }
    }
    json.append(value, start, length);
    json.append('"');
  }

  private static WritableArray buildTypeMap(Object value) {
    WritableArray typeArray = Arguments.createArray();

    if (value == null) {
      typeArray.pushInt(INT_NULL);
      return typeArray;
    }

    if (value instanceof Boolean) {
      Boolean boolValue = (Boolean) value;
      if (boolValue) {
        typeArray.pushInt(INT_BOOLEAN_TRUE);
      } else {
        typeArray.pushInt(INT_BOOLEAN_FALSE);
      }
      return typeArray;
    }

    if (value instanceof Integer) {
      typeArray.pushInt(INT_DOUBLE);
      typeArray.pushDouble(((Integer) value).doubleValue());
      return typeArray;
    }

    if (value instanceof Double) {
      Double doubleValue = (Double) value;

      if (Double.isInfinite(doubleValue)) {
        if (doubleValue.equals(Double.NEGATIVE_INFINITY)) {
          typeArray.pushInt(INT_NEGATIVE_INFINITY);
          return typeArray;
        }

        if (doubleValue.equals(Double.POSITIVE_INFINITY)) {
          typeArray.pushInt(INT_POSITIVE_INFINITY);
          return typeArray;
        }
      }

      if (Double.isNaN(doubleValue)) {
        typeArray.pushInt(INT_NAN);
        return typeArray;
      }

      typeArray.pushInt(INT_DOUBLE);
      typeArray.pushDouble(doubleValue);
      return typeArray;
    }

    if (value instanceof Float) {
      typeArray.pushInt(INT_DOUBLE);
      typeArray.pushDouble(((Float) value).doubleValue());
      return typeArray;
    }

    if (value instanceof Long) {
      typeArray.pushInt(INT_DOUBLE);
      typeArray.pushDouble(((Long) value).doubleValue());
      return typeArray;
    }

    if (value instanceof String) {
      if (value == "") {
        typeArray.pushInt(INT_STRING_EMPTY);
      } else {
        typeArray.pushInt(INT_STRING);
        typeArray.pushString((String) value);
      }
      return typeArray;
    }

    if (Map.class.isAssignableFrom(value.getClass())) {
      typeArray.pushInt(INT_OBJECT);
      typeArray.pushMap(objectMapToWritable((Map<String, Object>) value));
      return typeArray;
    }

    if (List.class.isAssignableFrom(value.getClass())) {
      typeArray.pushInt(INT_ARRAY);
      List<Object> list = (List<Object>) value;
      Object[] array = list.toArray(new Object[list.size()]);
      typeArray.pushArray(objectArrayToWritable(array));
      return typeArray;
    }

    if (value instanceof DocumentReference) {
      typeArray.pushInt(INT_REFERENCE);
      typeArray.pushString(((DocumentReference) value).getPath());
      return typeArray;
    }

    if (value instanceof Timestamp) {
      typeArray.pushInt(INT_TIMESTAMP);
      WritableArray timestampArray = Arguments.createArray();
      timestampArray.pushDouble(((Timestamp) value).getSeconds());
      timestampArray.pushInt(((Timestamp) value).getNanoseconds());
      typeArray.pushArray(timestampArray);
      return typeArray;
    }

    if (value instanceof GeoPoint) {
      typeArray.pushInt(INT_GEOPOINT);
      WritableArray geopointArray = Arguments.createArray();
      geopointArray.pushDouble(((GeoPoint) value).getLatitude());
      geopointArray.pushDouble(((GeoPoint) value).getLongitude());
      typeArray.pushArray(geopointArray);
      return typeArray;
    }

    if (value instanceof Blob) {
      typeArray.pushInt(INT_BLOB);
      typeArray.pushString(Base64.encodeToString(((Blob) value).toBytes(), Base64.NO_WRAP));
      return typeArray;
    }

    if (value instanceof VectorValue) {
      typeArray.pushInt(INT_VECTOR);
      typeArray.pushArray(Arguments.fromArray(((VectorValue) value).toArray()));
      return typeArray;
    }

    Log.w(TAG, "Unknown object of type " + value.getClass());

    typeArray.pushInt(INT_UNKNOWN);
    return typeArray;
  }

  /**
   * Converts a ReadableMap to a usable format for Firestore (public access for native re-use in
   * brownfield apps)
   *
   * @param firestore FirebaseFirestore
   * @param readableMap ReadableMap
   * @return Map<>
   */
  public static Map<String, Object> parseReadableMap(
      FirebaseFirestore firestore, @Nullable ReadableMap readableMap) {
    Map<String, Object> map = new HashMap<>();
    if (readableMap == null) return map;

    ReadableMapKeySetIterator iterator = readableMap.keySetIterator();
    while (iterator.hasNextKey()) {
      String key = iterator.nextKey();
      map.put(key, parseTypeMap(firestore, readableMap.getArray(key)));
    }

    return map;
  }

  /**
   * Convert a RN array to a valid Firestore array
   *
   * @param firestore FirebaseFirestore
   * @param readableArray ReadableArray
   * @return List<Object>
   */
  static List<Object> parseReadableArray(
      FirebaseFirestore firestore, @Nullable ReadableArray readableArray) {
    List<Object> list = new ArrayList<>();
    if (readableArray == null) return list;

    for (int i = 0; i < readableArray.size(); i++) {
      list.add(parseTypeMap(firestore, readableArray.getArray(i)));
    }

    return list;
  }

  static Object parseTypeMap(FirebaseFirestore firestore, ReadableArray typeArray) {
    int value = typeArray.getInt(0);

    switch (value) {
      case INT_NAN:
        return Double.NaN;
      case INT_NEGATIVE_INFINITY:
        return Double.NEGATIVE_INFINITY;
      case INT_POSITIVE_INFINITY:
        return Double.POSITIVE_INFINITY;
      case INT_NULL:
        return null;
      case INT_DOCUMENTID:
        return FieldPath.documentId();
      case INT_BOOLEAN_TRUE:
        return true;
      case INT_BOOLEAN_FALSE:
        return false;
      case INT_NEGATIVE_ZERO:
        return -0.0;
      case INT_INTEGER:
        return (long) typeArray.getDouble(1);
      case INT_DOUBLE:
        return typeArray.getDouble(1);
      case INT_STRING:
        return typeArray.getString(1);
      case INT_STRING_EMPTY:
        return "";
      case INT_ARRAY:
        return parseReadableArray(firestore, typeArray.getArray(1));
      case INT_REFERENCE:
        return firestore.document(Objects.requireNonNull(typeArray.getString(1)));
      case INT_GEOPOINT:
        ReadableArray geopointArray = typeArray.getArray(1);
        return new GeoPoint(
            Objects.requireNonNull(geopointArray).getDouble(0), geopointArray.getDouble(1));
      case INT_TIMESTAMP:
        ReadableArray timestampArray = typeArray.getArray(1);
        return new Timestamp(
            (long) Objects.requireNonNull(timestampArray).getDouble(0), timestampArray.getInt(1));
      case INT_BLOB:
        return Blob.fromBytes(Base64.decode(typeArray.getString(1), Base64.NO_WRAP));
      case INT_FIELDVALUE:
        ReadableArray fieldValueArray = typeArray.getArray(1);
        String fieldValueType = Objects.requireNonNull(fieldValueArray).getString(0);

        if (Objects.requireNonNull(fieldValueType).equals("timestamp")) {
          return FieldValue.serverTimestamp();
        }

        if (Objects.requireNonNull(fieldValueType).equals("increment")) {
          return FieldValue.increment(fieldValueArray.getDouble(1));
        }

        if (Objects.requireNonNull(fieldValueType).equals("delete")) {
          return FieldValue.delete();
        }

        if (Objects.requireNonNull(fieldValueType).equals("array_union")) {
          ReadableArray elements = fieldValueArray.getArray(1);
          return FieldValue.arrayUnion(parseReadableArray(firestore, elements).toArray());
        }

        if (Objects.requireNonNull(fieldValueType).equals("array_remove")) {
          ReadableArray elements = fieldValueArray.getArray(1);
          return FieldValue.arrayRemove(parseReadableArray(firestore, elements).toArray());
        }
      case INT_OBJECT:
        return parseReadableMap(firestore, typeArray.getMap(1));
      case INT_VECTOR:
        ReadableArray vals = typeArray.getArray(1);
        int length = vals != null ? vals.size() : 0;
        double[] doubles = new double[length];
        for (int i = 0; i < length; i++) doubles[i] = vals.getDouble(i);
        return FieldValue.vector(doubles);
      case INT_UNKNOWN:
      default:
        return null;
    }
  }

  /**
   * Parse JS batches array from batch().commit()
   *
   * @param firestore FirebaseFirestore
   * @param readableArray ReadableArray
   * @return List<Object>
   */
  static List<Object> parseDocumentBatches(
      FirebaseFirestore firestore, ReadableArray readableArray) {
    List<Object> writes = new ArrayList<>(readableArray.size());

    for (int i = 0; i < readableArray.size(); i++) {
      Map<String, Object> write = new HashMap<>();
      ReadableMap map = readableArray.getMap(i);

      write.put(TYPE, map.getString(TYPE));
      write.put(KEY_PATH, map.getString(KEY_PATH));

      if (map.hasKey(KEY_DATA)) {
        write.put(KEY_DATA, parseReadableMap(firestore, map.getMap(KEY_DATA)));
      }

      if (map.hasKey(KEY_OPTIONS)) {
        write.put(KEY_OPTIONS, toHashMap(map.getMap(KEY_OPTIONS)));
      }

      writes.add(write);
    }

    return writes;
  }
}
