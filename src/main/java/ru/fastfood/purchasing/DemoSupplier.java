package ru.fastfood.purchasing;

import org.springframework.stereotype.Component;

@Component
class DemoSupplier implements SupplierPort {
    @Override
    public Reply replyTo(long purchaseId, String supplier) {
        return supplier.equals("Резервный поставщик") ? Reply.REFUSED : Reply.CONFIRMED;
    }
}
