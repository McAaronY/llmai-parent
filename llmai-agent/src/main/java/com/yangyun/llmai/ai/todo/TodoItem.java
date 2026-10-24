package com.yangyun.llmai.ai.todo;

/**
 * 待办项
 */
public record TodoItem(
        String id,
        String content,
        TodoStatus status,
        String activeForm
) {
    public TodoItem {
        if (id == null || id.isBlank()) throw new IllegalArgumentException("TodoItem id 不能为空");
        if (content == null || content.isBlank()) throw new IllegalArgumentException("TodoItem content 不能为空");
        if (status == null) throw new IllegalArgumentException("TodoItem status 不能为空");
        if (activeForm == null || activeForm.isBlank()) throw new IllegalArgumentException("TodoItem activeForm 不能为空");
    }
    public static TodoItem create(String id, String content, String activeForm) {
        return new TodoItem(id, content, TodoStatus.PENDING, activeForm);
    }
    public TodoItem inProgress() { return new TodoItem(id, content, TodoStatus.IN_PROGRESS, activeForm); }
    public TodoItem completed() { return new TodoItem(id, content, TodoStatus.COMPLETED, activeForm); }
}
