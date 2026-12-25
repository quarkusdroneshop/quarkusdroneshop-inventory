package io.quarkusdroneshop.inventory.domain;

import io.quarkus.hibernate.orm.panache.PanacheEntityBase;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** オプション部品の在庫。機材 ({@link Inventory}) とは別に持つ。 */
@Entity
@Table(name = "parts_stock")
public class PartStock extends PanacheEntityBase {

    /** 公開に載せる、反映済みの指図番号の数。 */
    static final int APPLIED_LIMIT = 100;

    @Id
    @Column(name = "part_id", length = 64)
    public String partId;

    public int quantity;

    /** 在庫がないとき、補充にかかる目安 (デモは秒で持つ)。 */
    @Column(name = "restock_seconds", nullable = false)
    public int restockSeconds = 120;

    @Column(name = "applied_work_order_ids", length = 8000, nullable = false)
    String applied = "";

    @Column(name = "updated_at", nullable = false)
    public Instant updatedAt;

    protected PartStock() {
    }

    public PartStock(String partId, int quantity) {
        this.partId = partId;
        this.quantity = quantity;
        this.updatedAt = Instant.now();
    }

    public void restock(int newQuantity) {
        quantity = newQuantity;
        updatedAt = Instant.now();
    }

    /** 指図の分をまとめて使う。足りなくても 0 より下げない。戻り値は、全部引けたかどうか。 */
    public boolean consume(String workOrderId, int count) {
        boolean enough = quantity >= count;
        quantity = Math.max(0, quantity - count);
        Deque<String> ids = new ArrayDeque<>(appliedWorkOrderIds());
        ids.addLast(workOrderId);
        while (ids.size() > APPLIED_LIMIT) {
            ids.removeFirst();
        }
        applied = String.join(",", ids);
        updatedAt = Instant.now();
        return enough;
    }

    public List<String> appliedWorkOrderIds() {
        return applied.isEmpty() ? new ArrayList<>() : new ArrayList<>(List.of(applied.split(",")));
    }
}
