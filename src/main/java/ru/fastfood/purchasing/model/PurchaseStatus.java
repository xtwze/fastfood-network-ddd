package ru.fastfood.purchasing.model;

public enum PurchaseStatus {
    DRAFT("Черновик"),
    SENT("Отправлен поставщику"),
    CONFIRMED("Подтверждён"),
    REFUSED("Поставщик отказал"),
    SHIPPED("Отгружена"),
    ARRIVED("Прибыла"),
    PASSED("Проверка пройдена"),
    FAILED("Обнаружен брак"),
    ACCEPTED("Принята"),
    RETURN_PENDING("Оформлен возврат"),
    RETURNED("Возвращена");

    private final String label;

    PurchaseStatus(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
