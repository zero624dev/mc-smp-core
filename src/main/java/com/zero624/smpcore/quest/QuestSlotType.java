package com.zero624.smpcore.quest;

public enum QuestSlotType {
    SHORT("순환 퀘스트"),
    DAILY("일일 퀘스트");

    private final String label;

    QuestSlotType(String label) {
        this.label = label;
    }

    public String label() { return label; }
}
