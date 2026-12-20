# Delta feed contract

The sample implements `GET /delta/{collection}?account=demo-user&cursor=0`. It also accepts `Authorization: Bearer demo-user` as a demo-only way to select an account for the framework bridges. Neither mechanism authenticates users. A production server must validate the bearer token and derive account identity from it.

Example response:

```json
{
  "changes": [
    { "id": "note-1", "kind": "UPSERT", "record": { "title": "Edited" }, "version": "2" },
    { "id": "note-2", "kind": "DELETE", "version": "3" }
  ],
  "next_cursor": "42",
  "has_more": false
}
```

`cursor` is opaque to the SDK. A null cursor asks for a complete, consistent feed of current records (or retained history that reconstructs them). The server returns changes after a non-null cursor in stable order. Every deleted record needs a tombstone. If `has_more` is true, `next_cursor` must advance.

If the server no longer has the history needed for a cursor, it should return a recognizable expired-cursor response such as HTTP 410. The app's transport adapter maps that response to `CursorExpiredException`. KoruSync then requests a null-cursor full feed, stages it, and swaps it in after the final page. The server must keep that full feed consistent across pages. The reference server retains all history, so it never expires a cursor.

The sample server stores a change log in SQLite. `/demo/put` and `/demo/delete` create changes for testing. The Android sample maps this wire format to `RecordChange` values through `HttpDeltaTransport`.
