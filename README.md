# quarkusdroneshop-inventory

Quarkus ベースの在庫管理マイクロサービス。ドリンク製造マイクロサービス (QDCA10/QDCA10Pro) からの在庫切れ (86'd) イベントを受け取り、在庫補充コマンドを処理します。

- **バージョン**: 5.0.0-SNAPSHOT
- **Quarkus**: 4.0.1

## アーキテクチャ

```
quarkusdroneshop-qdca10 / quarkusdroneshop-qdca10pro
    │  inventory-in (dev) / shop-asite.inventory-in (prod) ──▶
    ▼
quarkusdroneshop-inventory
    │
    └──▶ inventory-out    (補充完了通知)
```

## Kafka トピック

| チャネル | dev トピック | prod トピック | 方向 |
|---|---|---|---|
| inventory-in | `inventory-in` | `shop-asite.inventory-in` | 受信 |
| inventory-out | `inventory-out` | `inventory-out` | 送信 |
| component-stock-quantity | `dataproduct-component-stock-quantity` | 同左 | 受信 |
| parts-consume | `request-parts-consume` (失敗は `.dlq`) | 同左 | 受信 |
| parts-stock | `dataproduct-parts-stock` | 同左 | 送信 |

## パーツ在庫

オプション部品の在庫を持ちます。初期値は 999 で、`src/main/resources/parts-initial.txt` の部品を登録します。

| 入口 | 内容 |
|---|---|
| `GET /inventory/parts` | 一覧 |
| `POST /inventory/parts/restock` | `{"partId":"CAMERA_4K","quantity":50}` で在庫数を置き換える。知らない部品は登録する。`restockSeconds` (補充の目安、秒) も指定できる |
| `request-parts-consume` (受信) | 指図が使った部品を1個ずつ減らす。同じ `eventId` は1回だけ |
| `dataproduct-parts-stock` (送信) | 部品ごとの在庫数と、反映した指図番号 (直近100件) |

スキーマは `src/main/resources/avro` にあり、アプリは登録しません。在庫は、今のスキーマ生成の設定では再起動で初期値に戻ります。

## 在庫補充コマンド例

```json
{"commandType":"RESTOCK_INVENTORY_COMMAND","item":"QDC_A101","quantity":0}
```

## ローカル開発

```shell
git clone https://github.com/quarkusdroneshop/quarkusdroneshop-support.git
cd quarkusdroneshop-support
docker compose up

cd ../quarkusdroneshop-inventory
./mvnw quarkus:dev
```

## 環境変数 (本番)

| 変数名 | 説明 |
|---|---|
| `KAFKA_BOOTSTRAP_URLS` | Kafka ブローカー URL |
| `APICURIO_REGISTRY_URL` | スキーマの取得先 |
| `PGSQL_URL`、`PGSQL_PASS` | DB の接続先 (ユーザーは `droneshopadmin`) |

## パッケージング

```shell
# JVM モード
./mvnw package
java -jar target/quarkus-coffesshop-inventory-1.0.0-SNAPSHOT-runner.jar

# ネイティブビルド
./mvnw package -Pnative -Dquarkus.native.container-build=true
./target/quarkus-coffesshop-inventory-1.0.0-SNAPSHOT-runner
```

## 参考

- [Quarkus](https://quarkus.io/)
- [quarkusdroneshop.github.io](https://quarkusdroneshop.github.io)
