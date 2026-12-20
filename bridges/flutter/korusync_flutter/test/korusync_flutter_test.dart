import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:korusync_flutter/korusync_flutter.dart';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('korusync_flutter');
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
          calls.add(call);
          if (call.method == 'all') {
            return [
              {'id': 'one', 'json': '{"title":"Local"}', 'serverVersion': '2'},
            ];
          }
          if (call.method == 'refresh') {
            return {'changedRecords': 1, 'cursor': '3'};
          }
          return null;
        });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  test('passes account scope and returns local records', () async {
    final cache = KoruSyncFlutter('user-1');
    await cache.open(baseUrl: 'https://example.com', bearerToken: 'token');
    final records = await cache.all('notes');
    expect(records.single.data, {'title': 'Local'});
    expect(calls.first.arguments, {
      'accountId': 'user-1',
      'baseUrl': 'https://example.com',
      'bearerToken': 'token',
    });
    expect((calls.last.arguments as Map)['collection'], 'notes');
  });

  test('returns delta refresh result', () async {
    final result = await KoruSyncFlutter('user-2').refresh('notes');
    expect(result.changedRecords, 1);
    expect(result.cursor, '3');
    expect((calls.single.arguments as Map)['accountId'], 'user-2');
  });
}
