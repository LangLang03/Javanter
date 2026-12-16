package cn.langlang.javanter.language;

import java.util.List;

/** Overloads visible at a call site plus the argument slot the caret is in. */
public record SignatureHelp(String name, List<Signature> signatures, int active) {
    public record Signature(String label, String returnType, String owner, String documentation) {}
}
