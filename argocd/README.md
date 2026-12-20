# 品質ゲートと ArgoCD によるリリース (inventory)

品質ゲートを通ったイメージだけを、人の承認なしで、リリースします。通らなかったときは、人が判断して、ArgoCD で Sync します。
仕組みは `quarkusdroneshop-web` と同じです (`quarkusdroneshop-web/argocd/README.md` を参照)。違うのは、candidate の隔離です。

| パス | 内容 |
|---|---|
| `deploy/base/` | 本番扱いの `inventory` (Deployment・Service・Route)。ArgoCD が管理する |
| `deploy/candidate/` | テスト専用の `inventory-candidate`。Pipeline が起動し、終わったら消す (ArgoCD の管理外) |
| `argocd/application.yaml` | ArgoCD の Application。自動 Sync は、設定しない |
| `argocd/rbac.yaml` | Pipeline が、Application を更新・Sync できるようにする (web と同じ内容) |

## なぜ candidate を隔離するか

`inventory` は、本番の Kafka を読み、DB に書きます。candidate をそのままつなぐと、同じ Kafka グループ (`inventory-group`) で、実際の補充の指示を横取りします。
そのため、次のように、本番から切り離します。

1. **Kafka を読まない**: `inventory-in` と `component-stock-quantity` の受信を、`-D` (システムプロパティ) で無効にする
   (ハイフンを含む名前を、環境変数で渡すと、別の設定として読まれて、起動に失敗します)
2. **DB を分ける**: 専用のスキーマ `droneshop_candidate_inventory` を使う。Pipeline が、作り直し、終わったら消す。表は、`inventory` (Hibernate の `drop-and-create`) が作る

`inventory` は、Kafka への送信 (`mp.messaging.outgoing`) を持ちません (`inventory-out` は、Debezium Outbox の経路で、candidate の表は、本番のコネクタの対象外です)。
本番のスキーマ `droneshop` には、触れません (スキーマ名は、Pipeline の中で、固定です)。

## 導入 (クラスタごとに 1 回。クラスタを変更する作業)

`quarkusdroneshop-web/argocd/README.md` の導入 (OpenShift GitOps、ラベル、`rbac.yaml`) が、済んでいること。そのうえで、

1. `oc apply -f argocd/application.yaml`
2. すでに動いている `inventory` (`oc new-app` で作ったもの) の引き継ぎ:
   環境変数が、値の直書き (`value`) になっているため、そのままでは、ArgoCD が、ConfigMap から読む形 (`valueFrom`) に、変えられません。
   Deployment `inventory` を 1 回だけ削除し、すぐに、Application を Sync してください (Service と Route は、そのまま引き継ぎます)。
   `inventory` が、数十秒、止まります。

## 人が判断して Sync するとき

Application `quarkusdroneshop-inventory` を、ArgoCD の画面で開き、注釈 `quarkusdroneshop.io/report-url` のレポートを確認してから、Sync します。
