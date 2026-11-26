package com.miniwriter.tools;

public record ToolResult(boolean ok, String text) {

    public static ToolResult ok(String text) {
        return new ToolResult(true, text);
    }

    public static ToolResult fail(String text) {
        return new ToolResult(false, text);
    }
}