-- One row per upload batch from the watch. The body is opaque to the Worker
-- (newline-delimited JSON today; end-to-end encrypted later), so the relay
-- never needs to understand health data. Like an S3 bucket with a sequence number.
CREATE TABLE IF NOT EXISTS batches (
  id          INTEGER PRIMARY KEY AUTOINCREMENT,
  received_at INTEGER NOT NULL,          -- unix ms
  body        TEXT    NOT NULL
);
