しむゆっくり 2021 (Simyukkuri2021-modern)
===

ゆっくりのシミュレータを作ります。

このリポジトリは [sin-orb/Simyukkuri2021](https://github.com/sin-orb/Simyukkuri2021) のフォークで、ビルド基盤と起動まわりの近代化（モダナイズ）を目的とした派生版です。元のプロジェクトは Mimisuke 氏によって開発された以下のプロジェクトから派生したものです。

* https://ja.osdn.net/projects/simyukkuri/

本フォークでの変更点（Apache License 2.0 第4条(b)に基づく変更の明示）
---

* ビルドを raw javac（JDK 8）から **Gradle + JDK 21 ツールチェーン**へ移行。依存ライブラリ（Jackson）は Maven Central から取得し、`lib/` への jar 手置きを廃止
* Jackson を 2.9.9 から **2.18.13** へ更新（セーブデータ互換性はゴールデンテストで検証済み）
* 起動用 bat/sh スクリプト（17本）を廃止し、設定ファイル `simyukkuri.ini` + ブートストラップ方式に統一。ヒープサイズ・スレッド数を設定ファイルで指定可能に
* 初期ウィンドウ位置がタスクバーの裏に隠れる問題を修正（`getMaximumWindowBounds()` の原点基準に変更）
* テストの実行順依存を解消し、単独実行でも全件パスするよう修正
* CI を JDK 21 + Gradle に移行

設定ファイルの詳細は [docs/performance-config.md](docs/performance-config.md) をご覧ください。

システム要件
---

* ビルド: JDK 21（Gradle ツールチェーンが自動取得するため、手動インストールは不要な場合があります）
* 実行: JRE 21 以降
* JDK/JRE が要求するシステム要件を満たす環境

使用方法
---
1. このリポジトリをクローンします。
2. `./gradlew build`（Windows では `gradlew.bat build`）を実行すると、`build/libs/` に `Simyukkuri2021-modern.jar` が作成されます。
3. `java -jar build/libs/Simyukkuri2021-modern.jar` で実行してください。初回は jar と同じフォルダの `simyukkuri.ini` でヒープやスレッド数を調整できます（無くてもデフォルトで起動します）。
* または、binaries フォルダに過去のリリースが置いてあるのでそこから zip をダウンロードして解凍し、解凍フォルダ内の ReadMe.txt に従って実行してください（旧バージョンの手順です）。

プロジェクトに参加するには
---

[CONTRIBUTING](CONTRIBUTING.md)をご覧ください。

ライセンス
---

しむゆっくりは「[Apache License, Version 2.0](https://www.apache.org/licenses/LICENSE-2.0)」でライセンスされています。

詳しくは[LICENSE](LICENSE)をご覧ください。また帰属表示については [NOTICE.md](NOTICE.md) をご覧ください。

Git管理される前の変更履歴
---

[これまでの変更履歴](CHANGELOG.txt)を御覧ください。
