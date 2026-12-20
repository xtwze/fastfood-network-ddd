package ru.fastfood.purchasing;

public interface SupplierPort {
    enum Reply { CONFIRMED, REFUSED }

    Reply replyTo(long purchaseId, String supplier);
}
