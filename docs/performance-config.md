# 起動設定 (simyukkuri.ini) スキーマ

Phase 0 で導入した起動設定ファイルの仕様。実装は
`org.simyukkuri.system.PerformanceConfig`（読み取り）と
`org.simyukkuri.Bootstrap`（jar のエントリポイント）。

## ファイルの探索順

1. システムプロパティ `simyukkuri.config` で指定されたパス
2. 起動時のカレントディレクトリにある `simyukkuri.ini`
3. jar（またはクラス配置ディレクトリ）と同じディレクトリにある `simyukkuri.ini`

どれも存在しない場合は、すべてデフォルト値で動作する（エラーにしない）。

## 書式

- INI 形式。セクションは `[performance]` のみを使用する（他のセクションは読み捨てる）
- コメントは `#` または `;` で始まる行
- 未知のキーは読み捨てる（前方互換のため）
- 値の変更は再起動で反映される

## キー

| キー | 型 | デフォルト | 丸め規則 |
| --- | --- | --- | --- |
| `threads` | `auto` または整数 | `auto` | 下記参照 |
| `renderer` | `java2d` / `gpu` | `java2d` | それ以外は `java2d` |
| `renderpath` | `legacy` / `snapshot` | `legacy` | それ以外は `legacy` |
| `heap` | MB 単位の数値、または `m` / `g` サフィックス付き文字列 | 未指定（JVM デフォルト） | 下記参照 |
| `metrics` | `on` / `off` | `off` | `on` 以外は `off` |

### threads

- `auto`: 論理プロセッサ数（`Runtime.availableProcessors()`）− 1。描画・OS 用に 1 つ残すため。最小値は 1（1 コア環境では 1）
- 数値: 1..論理プロセッサ数の範囲内ならその値。範囲外は `auto` に丸める
- 解釈できない文字列は `auto` に丸める
- Phase 0 では読み捨て（実効値は Bootstrap の起動ログに出力される）。並列化は Phase 4 で有効化される

### renderer

- `java2d`: 従来描画（フォールバック）
- `gpu`: GPU 描画（Phase 3 で有効化。それまでは読み捨て）

### renderpath

- Phase 2（ロック分離）の描画経路切替。`renderer`（Phase 3 の描画エンジン
  切替）とは意味が衝突するため別キーにした
- `legacy`: 従来経路。EDT が `SimYukkuri.lock` 内で全描画を行う
- `snapshot`: ゲームスレッドが tick 直後に解決済み描画リスト DTO
  （`org.simyukkuri.draw.FrameSnapshot`）を構築し、ダブルバッファで公開する。
  EDT は `SimYukkuri.lock` を取らず、最新 DTO の blit のみを行う
  （選択中個体のステータス表示だけは短時間のロック読みで残る）
- `snapshot` の場合のみ有効。それ以外（未設定・`legacy`・解釈不能な値）は
  `legacy` に丸める。デフォルトは `legacy`
- 段階移行: U1・U2 では `snapshot` を指定しても構築と公開のみを行い、実際の
  描画は従来経路だった。U3 から DTO の消費（EDT のロックなし描画）も
  スナップショット経路で行う。既定の反転は U6 で判断する

### heap

- 書式: `4096`（MB）、`4096m`、`4g` のいずれか。大文字小文字は区別しない
- 有効範囲: 128MB .. 1TB。範囲外・解釈不能な値は「未指定」として扱う
- 指定がある場合、Bootstrap が `-Xmx<値>m -XX:+HeapDumpOnOutOfMemoryError
  -Dsimyukkuri.bootstrapped=true` を付けて本体を子 JVM として再起動する
- 起動時には本体側で実効ヒープ（`Runtime.maxMemory()`）がログ出力されるため、
  指定が効いたかは `[SimYukkuri] maxHeap=...` の行で検証できる

### metrics

- Phase 1 の計測ロギング (`org.simyukkuri.system.PerformanceMetrics`) の有効化キー
- `on` の場合のみ有効。それ以外（未設定・`off`・解釈不能な値）は無効に丸める。
  デフォルトは無効で、通常プレイには影響しない
- 有効時は、ゲームスレッドと EDT が取り合う `SimYukkuri.lock` の待ち時間・
  保持時間、stepRun 時間、EDT のディスパッチ遅延を集計し、10 秒ごとに
  `[Metrics]` プレフィックス付きの行（系列ごとに件数・平均・最大）を
  標準出力へ出す。Phase 2（ロック分離）の設計判断に使う実測値取り専用
- `renderpath = snapshot` のときは、スナップショット DTO の構築時間
  （`snapshotBuild` 系列）も同じ行に集計される

## 旧スクリプトとの対応

| 旧ファイル | 置き換え |
| --- | --- |
| `build/start_2GB.bat` 等 (2/3/4/8GB、英版含む) | `heap` キー + Bootstrap 再起動 |
| `build/build.bat` / `build/build.sh` | Gradle (`./gradlew build`) |
| `build/run_tests.bat` / `run_tests.sh` | `./gradlew test` |
| `build/run_editor.bat` 等 | `java -jar Simyukkuri.jar --editor` |
