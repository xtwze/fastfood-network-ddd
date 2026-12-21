package ru.fastfood.purchasing.api;

public interface SupplierPort {
    enum Reply { CONFIRMED, REFUSED }

    Reply replyTo(long purchaseId, String supplier);
}
