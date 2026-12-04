package com.jLu.dto;

// Implements: [REQ-07][AC-43] tasks.md T099/T100 — plan.md#3.5 Page<T> 契约（items/page/size/total）
import java.util.List;

public class Page<T> {

    private List<T> items;
    private int page;
    private int size;
    private long total;

    public List<T> getItems() { return items; }
    public void setItems(List<T> items) { this.items = items; }

    public int getPage() { return page; }
    public void setPage(int page) { this.page = page; }

    public int getSize() { return size; }
    public void setSize(int size) { this.size = size; }

    public long getTotal() { return total; }
    public void setTotal(long total) { this.total = total; }
}
