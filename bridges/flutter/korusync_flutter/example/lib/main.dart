import 'package:flutter/material.dart';
import 'package:korusync_flutter/korusync_flutter.dart';

void main() => runApp(const KoruSyncExample());

class KoruSyncExample extends StatefulWidget {
  const KoruSyncExample({super.key});

  @override
  State<KoruSyncExample> createState() => _KoruSyncExampleState();
}

class _KoruSyncExampleState extends State<KoruSyncExample> {
  final cache = KoruSyncFlutter('demo-user');
  List<CachedRecord> notes = [];
  String message = 'Opening cache';

  @override
  void initState() {
    super.initState();
    _load();
  }

  Future<void> _load() async {
    try {
      await cache.open(
        baseUrl: 'http://10.0.2.2:8000',
        bearerToken: 'demo-user',
      );
      final local = await cache.all('notes');
      if (mounted) {
        setState(() {
          notes = local;
          message = 'Showing local notes';
        });
      }
      await _refresh();
    } catch (error) {
      if (mounted) setState(() => message = error.toString());
    }
  }

  Future<void> _refresh() async {
    try {
      final result = await cache.refresh('notes');
      final current = await cache.all('notes');
      if (mounted) {
        setState(() {
          notes = current;
          message = 'Synced ${result.changedRecords} changes';
        });
      }
    } catch (error) {
      if (mounted) setState(() => message = error.toString());
    }
  }

  @override
  Widget build(BuildContext context) => MaterialApp(
    home: Scaffold(
      appBar: AppBar(title: const Text('KoruSync Android cache')),
      body: Column(
        children: [
          Text(message),
          Expanded(
            child: ListView(
              children: notes
                  .map(
                    (record) => ListTile(
                      title: Text(record.id),
                      subtitle: Text(record.json),
                    ),
                  )
                  .toList(),
            ),
          ),
        ],
      ),
      floatingActionButton: FloatingActionButton(
        onPressed: _refresh,
        child: const Icon(Icons.refresh),
      ),
    ),
  );
}
