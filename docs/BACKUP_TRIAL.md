# SpinLog バックアップ形式の試作 v1（合成データ専用）

**アプリのバックアップ機能ではありません。** コードは `:core` の JVM テスト用ソースにのみ置き、
APK・Room・設定ファイル・ストレージ選択・Spotify の取り込み処理には接続しません。
`SpinLogBackupTrial.export` は検証済みスナップショットから ZIP のバイト列を生成し、
`inspect` は全検査に成功した場合だけメモリ上にスナップショットを返します。既存データに書き込みません。

**保存先選択の前に表示する注意文案：** この ZIP は暗号化されていません。
再生履歴・取り込み記録・表示設定・名称補正が第三者に読まれる可能性があります。
クラウドを選ぶと同期される場合があります。共有しない保存先を選んでください。
チェックサムで偶発的な破損を検出できますが、改ざん防止、本人確認、機密性は保証しません。

## 固定形式

- 標準 ZIP、STORED 固定。先頭から `spinlog.json`（UTF-8）、`sha256.txt`（前者の SHA-256、
  小文字16進 ASCII 64文字、改行なし）のみ。パス展開なし。CRC、チェックサム、中央ディレクトリ、
  終端まで JDK の固定出力（ローカル日時 2000-01-01 00:00）と照合。一般の再圧縮は非対応。
- JSON のキー順・個数・配列長は固定。ルートは
  `{"format":"spinlog-trial","version":1,"history":[],"imports":[],"filters":[true,false,true,false,"BY_TIME"],"aliases":[]}`。
  未知バージョン、余分な項目、重複、型の相違を拒否。各リスト内の1件は次の順の配列。
- `history`：`recordHash, playedAtEpochMs, msPlayed, mediaType, trackName, artistName,
  albumName, spotifyTrackUri, episodeName, showName, spotifyEpisodeUri, audiobookTitle,
  audiobookChapterTitle, audiobookUri, platformRaw, deviceFamily, connCountry, reasonStart,
  reasonEnd, shuffle, skipped, offline, incognitoMode`。現行パーサーの正規化済み型を明示列挙し、
  元データの IP・ユーザー識別子等は入力しない。既存の RecordHasher でハッシュを再計算。
  プラットフォームが空文字の場合は、保存時に区別が失われた null 由来も許す。
- `imports`：`id, importedAtEpochMs, filesProcessed, validRecordCount, insertedCount,
  duplicateSkippedCount, invalidRecordCount`。ファイル名は識別情報を含み得るため持ち出さない。
  正常件数と追加＋重複、追加合計と履歴総数が一致する全量スナップショットのみ。
- `filters`：30秒条件、ポッドキャスト・動画・オーディオブックを含むか、順位基準。
  通信許可は移送しない。認証情報・署名鍵・画像キャッシュも対象外。
- `aliases`：`token, field, value`。小文字16進64文字の照合用トークン、
  ARTIST / TRACK / ALBUM、表示文字列。各組1件。ここでは形式検査のみで、照合・承認・適用はしない。
  ハッシュ化されたトークンも非公開情報として扱う。

## 検証と境界

`./gradlew :core:test --tests '*SpinLogBackupTrialTest'`。生成・検査ともメモリ内の小規模試作に限定。
JSON 4,194,304 バイト、ZIP 4,194,816 バイト、履歴 10,000 件、取り込み 1,000 件、
補正 5,000 件を上限とする。上限超過で切り詰めず全体を拒否する。実履歴や大規模運用には未対応。

プラットフォームの原文は既存ハッシュの一部。接続国は本試作では往復同一性のため保持するが、製品化では用途を確認し、不要なら除外する。
本番接続前に、ストリーム受信時点からの上限・取消、安定した ZIP 互換性、全履歴の容量、
自由入力欄の機微情報、補正先の照合・競合、既存の通信同意を復活させないことを再確認する。
読み取りの一貫性、初期化・取り込み・復元の排他、複数保存先の原子性、途中終了・容量不足時の
旧データ維持、Android での復旧検証と明示承認が必要。これらは本試作の合格をもって代替しない。
