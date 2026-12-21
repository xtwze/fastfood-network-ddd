package ru.fastfood.purchasing.adapter;

import org.springframework.stereotype.Component;

import ru.fastfood.purchasing.api.SupplierPort;

@Component
class DemoSupplier implements SupplierPort {
    @Override
    public Reply replyTo(long purchaseId, String supplier) {
        return supplier.equals("Резервный поставщик") ? Reply.REFUSED : Reply.CONFIRMED;
    }
}
