# clipboard-sync

Mac・Linux（Wayland）・Android の間で、コピーした内容（テキスト・画像）を Tailscale 経由で双方向に自動同期するツール。

- **方向**: Mac ⇔ Linux ⇔ Android の双方向（Linux が中継する）
- **ネットワーク**: Tailscale（追加の認証・暗号化設定は不要）。Linux と Android は Tailscale の外からの接続を受け付けない
- **対応コンテンツ**: テキスト、画像（画像のまま貼り付けられる。PNG 以外は PNG に変換して送る）

## 構成

```
mac-sender/        # Swift 製デーモン（macOS）
linux-receiver/    # Go 製 HTTP サーバー（Linux / Wayland）
launchd/           # Mac 自動起動設定
systemd/           # Linux 自動起動設定
android/           # Kotlin 製アプリ（Android 13 以降）
```

### 動作フロー

```
Mac -> Linux:
  [Mac] NSPasteboard をポーリング
    → 変更を検知
    → HTTP POST（テキスト or PNG バイナリ）→ [Linux:8765]
      → wl-copy でクリップボードにセット

Linux -> Mac:
  [Linux] KDE Klipper の変更シグナルを受けて wl-paste で読む
    （シグナルが使えない環境では 5 秒ごとにポーリング）
    → HTTP POST（テキスト or PNG バイナリ）→ [Mac:8766]
      → NSPasteboard にセット

Android -> Linux（-> Mac）:
  [Android] コピー時に出るシステムの表示を検知し、クリップボードを読む
    → HTTP POST（テキスト or PNG バイナリ）→ [Linux:8765]
      → wl-copy でセットし、Mac にも中継

Linux（<- Mac）-> Android:
  [Linux] 自分の変更、または Mac から受信した内容
    → HTTP POST → [Android:8767]
      → クリップボードにセット（届かないときは 2 分間再送）
```

どの端末も「送信」と「受信」を同じプロセス内で行う。
相手から受信してセットした内容は「自分がセットしたもの」と見分け、送り返さない
（そうしないと端末間で無限にエコーし続けてしまう）。
Linux は、受信した内容を送信元以外の端末にだけ中継する。Mac と Android は直接は通信しないので、
この 2 台の間の同期には Linux が起動している必要がある。

## セットアップ

### 前提条件

- 使う端末（Mac / Linux / Android）が同一の Tailscale ネットワークに接続済み
- Linux に `wl-clipboard` がインストール済み

  ```bash
  sudo apt install wl-clipboard
  ```

---

### Linux 側（送受信デーモン）

**1. ビルド**

```bash
cd linux-receiver
go build -o ~/bin/clipboard-receiver .
```

**2. `systemd/clipboard-sync.service` を編集して Mac への送信先を設定**

Linux → Mac 方向を有効にするには、`Environment=CLIPBOARD_SYNC_MAC_HOST=...` の行の
コメントを外し、Mac の Tailscale IP に書き換える（`CLIPBOARD_SYNC_MAC_PORT` は
Mac 側の待受ポートに合わせる。デフォルト `8766`）。

**3. systemd user service として登録**

```bash
mkdir -p ~/.config/systemd/user
cp systemd/clipboard-sync.service ~/.config/systemd/user/
systemctl --user daemon-reload
systemctl --user enable --now clipboard-sync
```

**4. 動作確認**

```bash
systemctl --user status clipboard-sync
journalctl --user -u clipboard-sync -f
```

> **Wayland 環境変数について**
> `WAYLAND_DISPLAY` が自動設定されない場合は、`~/.config/systemd/user/clipboard-sync.service` の
> `Environment=WAYLAND_DISPLAY=wayland-0` 行をアンコメントして調整してください。

---

### Mac 側（送受信デーモン）

**1. ビルド**

```bash
cd mac-sender
swift build -c release
```

**2. launchd plist を編集**

`launchd/com.user.clipboard-sync.plist` の以下2箇所を書き換える：

| プレースホルダー | 設定値 |
|---|---|
| `YOUR_USERNAME` | Mac のユーザー名 |
| `YOUR_LINUX_TAILSCALE_IP` | Linux の Tailscale IP またはホスト名 |

**3. launchd に登録**

```bash
cp launchd/com.user.clipboard-sync.plist ~/Library/LaunchAgents/
launchctl load ~/Library/LaunchAgents/com.user.clipboard-sync.plist
```

**4. 動作確認**

```bash
tail -f /tmp/clipboard-sync.log
tail -f /tmp/clipboard-sync.err
```

---

### Android 側

Android 13 以降が必要。Pixel 10（Android 16）で動作を確認している。

**1. スマホを adb でつなぐ**

「開発者向けオプション」で「USB デバッグ」をオンにして USB でつなぐ。ケーブルなしなら
「ワイヤレス デバッグ」をオンにし、同じ Wi-Fi から次のようにつなぐ。

```bash
adb pair <IP>:<ペア設定のポート> <6 桁のコード>   # 「ペア設定コードによるデバイスのペア設定」の画面に出る
adb connect <IP>:<接続用のポート>                 # ひとつ前の画面に出る。ペア設定とは別の番号
```

**2. ビルドしてインストール**

```bash
cd android
ANDROID_HOME=~/Android/Sdk ./gradlew installDebug
```

APK は `android/app/build/outputs/apk/debug/app-debug.apk` にできる。

**3. アプリを開いて、上から順に設定**

1. Linux の Tailscale IP を入れて「保存」（ポートを変えた場合は `IP:ポート`）
2. 「設定を開く」→ ユーザー補助で Clipboard Sync をオン
3. 「許可する」→ 電池の最適化から外す。通信は Tailscale を通るので、Tailscale アプリも
   「アプリのバッテリー使用量」で「制限なし」にしておくとよい

「● 動作中」と出れば準備完了。

**4. Linux 側に Android の送信先を設定**

```bash
mkdir -p ~/.config/systemd/user/clipboard-sync.service.d
cat > ~/.config/systemd/user/clipboard-sync.service.d/android.conf <<'EOF'
[Service]
Environment=CLIPBOARD_SYNC_ANDROID_HOST=<Android の Tailscale IP>
EOF
systemctl --user daemon-reload && systemctl --user restart clipboard-sync
```

#### 仕組みと制限

- Android 10 以降、裏にいるアプリはクリップボードを読めない。そこでユーザー補助サービスがコピー時の
  システムの表示を検知し、見えない 1px の窓を一瞬だけ開いてフォーカスを得て読む。画面の内容は読み取らない
- 検知の合図は Android の版で違う。Android 16 の 36.0 では読み上げ用の「コピーしました」が届くが、
  36.1 では届かないため、コピー表示の窓が開いたことを合図にしている
- 36.1 では、コピー表示が残っている間に続けてコピーしても合図が来ない。約 7 秒後に読み直して拾うので、
  その分遅れることがある
- 「秘密」の印（`EXTRA_IS_SENSITIVE`）が付いた内容は送らない。印を付けるかどうかはコピー元のアプリによる
- 画像以外のファイルは対象外。画像は PNG に変換したあとで 50 MB まで
- 受信は、設定した Linux の IP からだけ受け付ける

---

## 使い方

登録後は自動的に起動します。どれかの端末でテキストや画像をコピーすると、ほかの端末のクリップボードに自動で反映されます。
大きな写真は、変換と転送に少し時間がかかります。

### 一時停止

パスワードマネージャー等からコピーするときは、フラグファイルで送信を一時停止できます（Mac / Linux 共通の仕組み。それぞれのマシン上で個別に効きます）。Android ではアプリの「一時停止」を使います。

```bash
touch ~/.clipboard-sync-pause   # 停止
rm ~/.clipboard-sync-pause      # 再開
```

### 除外アプリ（Mac のみ）

以下のアプリがフォアグラウンドにある間は、Mac → Linux 方向の自動送信をスキップします。

- 1Password
- Keychain Access
- Bitwarden

追加したい場合は `mac-sender/Sources/main.swift` の `excludedApps` に追記してください。
（Linux から送る方向には同等の仕組みはないため、除外したい場合は一時停止フラグを使ってください。）

---

## 設定

### 環境変数（Mac 側）

| 変数名 | デフォルト | 説明 |
|---|---|---|
| `CLIPBOARD_SYNC_HOST` | `localhost` | 送信先（Linux）のホスト名または IP |
| `CLIPBOARD_SYNC_PORT` | `8765` | 送信先（Linux）のポート番号 |
| `CLIPBOARD_SYNC_LISTEN_PORT` | `8766` | Linux からの受信を待ち受けるポート番号 |

launchd plist の `EnvironmentVariables` セクションで設定します。

### 環境変数（Linux 側）

| 変数名 | デフォルト | 説明 |
|---|---|---|
| `CLIPBOARD_SYNC_MAC_HOST` | （未設定） | 送信先（Mac）の Tailscale IP。未設定の場合 Linux → Mac 方向は無効になる |
| `CLIPBOARD_SYNC_MAC_PORT` | `8766` | 送信先（Mac）のポート番号 |
| `CLIPBOARD_SYNC_ANDROID_HOST` | （未設定） | 送信先（Android）の Tailscale IP。未設定の場合 Android へは送らない |
| `CLIPBOARD_SYNC_ANDROID_PORT` | `8767` | 送信先（Android）のポート番号 |
| `CLIPBOARD_SYNC_LISTEN_PORT` | `8765` | Mac / Android からの受信を待ち受けるポート番号 |

systemd service の `Environment=` 行で設定します。

---

## トラブルシューティング

**Mac → Linux の送信が届かない**
- Linux 側で `systemctl --user status clipboard-sync` を確認
- Tailscale の接続状態を確認（`tailscale status`）
- Linux のファイアウォールでポート 8765 が開いているか確認
- `rejected connection from ...` がログに出ていたら、送信先が LAN の IP になっている。Tailscale の IP に直す

**Linux → Mac の送信が届かない**
- Mac 側で `tail -f /tmp/clipboard-sync.err` に `[clipboard-receiver] listening on port 8766` が出ているか確認
- `launchd/com.user.clipboard-sync.plist` の `CLIPBOARD_SYNC_LISTEN_PORT` と、Linux 側の
  `CLIPBOARD_SYNC_MAC_PORT` が一致しているか確認
- macOS のファイアウォール（システム設定 > ネットワーク > ファイアウォール）で
  ビルドしたバイナリへの受信接続がブロックされていないか確認
- Linux 側で `journalctl --user -u clipboard-sync -f` を見て `forward to mac failed` が出ていないか確認

**Android のユーザー補助で「アクセスが拒否されました」と出る**
- ブラウザなどから入れた APK にかかる「制限付き設定」が原因。adb で解除してから、もう一度オンにする
  ```bash
  adb shell appops set com.haradashinya.clipboardsync ACCESS_RESTRICTED_SETTINGS allow
  ```
- アプリ情報の右上 ⋮ に「制限付き設定を許可」が出る場合は、そこからでも解除できる

**Android → Linux の送信が届かない**
- アプリに「● 動作中」と出ているか、その下の行にエラーが出ていないか確認
- `adb logcat -s ClipboardSync` を見ながらコピーする。`sent` が出れば送信できている。何も出なければコピーを
  検知できていない（Android の更新で合図が変わった可能性がある）

**Linux → Android の送信が届かない**
- Android の Tailscale がオンか、`CLIPBOARD_SYNC_ANDROID_HOST` が正しいか確認
- 画面を消しているときだけ届かないなら、Clipboard Sync と Tailscale を電池の最適化から外す
- `journalctl --user -u clipboard-sync -f` に `forward to android failed` が出ていないか確認

**画像が貼り付けられない**
- 貼り付け先のアプリが画像の貼り付けに対応しているか確認
- `wl-copy --version` / `wl-paste --version` で `wl-clipboard` のバージョンを確認
- KDE Klipper との競合が疑われる場合、一度 Klipper を無効化して試す

**`wl-copy: compositor doesn't support...` エラー**
- `WAYLAND_DISPLAY` が正しく設定されているか確認
- `echo $WAYLAND_DISPLAY` を実行して値を確認し、systemd service の `Environment=` に設定する

## スコープ外

- クリップボード履歴（直近の 1 件のみ同期）
