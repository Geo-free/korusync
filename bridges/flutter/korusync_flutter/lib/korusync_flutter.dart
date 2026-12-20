import 'dart:convert';

import 'package:flutter/services.dart';

class CachedRecord {
  const CachedRecord(this.id, this.json, this.serverVersion);
  final String id;
  final String json;
  final String? serverVersion;
  Object? get data => jsonDecode(json);

  factory CachedRecord.fromMap(Map<Object?, Object?> value) => CachedRecord(
    value['id'] as String,
    value['json'] as String,
    value['serverVersion'] as String?,
  );
}

class RefreshResult {
  const RefreshResult(this.changedRecords, this.cursor);
  final int changedRecords;
  final String cursor;
}

/// Android-only bridge to the encrypted KoruSync Room cache.
class KoruSyncFlutter {
  KoruSyncFlutter(this.accountId) {
    if (accountId.trim().isEmpty) {
      throw ArgumentError.value(accountId, 'accountId');
    }
  }

  static const MethodChannel _channel = MethodChannel('korusync_flutter');
  final String accountId;

  Future<void> open({required String baseUrl, String bearerToken = ''}) =>
      _call<void>('open', {'baseUrl': baseUrl, 'bearerToken': bearerToken});

  Future<List<CachedRecord>> all(String collection) async {
    final rows = await _call<List<dynamic>>('all', {'collection': collection});
    return rows!
        .map((row) => CachedRecord.fromMap(row as Map<Object?, Object?>))
        .toList();
  }

  Future<CachedRecord?> get(String collection, String id) async {
    final row = await _call<Map<dynamic, dynamic>>('get', {
      'collection': collection,
      'id': id,
    });
    return row == null ? null : CachedRecord.fromMap(row);
  }

  Future<RefreshResult> refresh(String collection) async {
    final result = (await _call<Map<dynamic, dynamic>>('refresh', {
      'collection': collection,
    }))!;
    return RefreshResult(
      result['changedRecords'] as int,
      result['cursor'] as String,
    );
  }

  Future<void> refreshAll() => _call<void>('refreshAll');
  Future<void> invalidate(String collection) =>
      _call<void>('invalidate', {'collection': collection});
  Future<void> close() => _call<void>('close');
  Future<void> clearAccount() => _call<void>('clearAccount');

  Future<T?> _call<T>(String method, [Map<String, Object?> args = const {}]) =>
      _channel.invokeMethod<T>(method, {'accountId': accountId, ...args});
}
