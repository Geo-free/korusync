export interface CachedRecord {
  id: string;
  json: string;
  serverVersion: string | null;
}

export interface RefreshResult {
  changedRecords: number;
  cursor: string;
}

/** Android-only cache client. Create a new instance for each signed-in account. */
export class KoruSync {
  constructor(accountId: string);
  open(options: { baseUrl: string; bearerToken?: string }): Promise<void>;
  all(collection: string): Promise<CachedRecord[]>;
  get(collection: string, id: string): Promise<CachedRecord | null>;
  refresh(collection: string): Promise<RefreshResult>;
  refreshAll(): Promise<void>;
  invalidate(collection: string): Promise<void>;
  close(): Promise<void>;
  clearAccount(): Promise<void>;
}
