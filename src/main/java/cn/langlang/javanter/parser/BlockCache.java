package cn.langlang.javanter.parser;

import cn.langlang.javanter.ast.statement.BlockStatement;
import cn.langlang.javanter.lexer.Token;
import java.util.*;

/** Per-document cache. Only identical tokens at identical source coordinates can share a tree. */
public final class BlockCache {
    private record Range(int start, int end, BlockStatement tree) {}
    private final List<Token> tokens;
    private final Map<Long,Range> blocks = new HashMap<>();
    private final Map<Token,Integer> positions = new IdentityHashMap<>();
    private int reused;

    public BlockCache(List<Token> input) {
        tokens = new ArrayList<>(input);
        for (int i=0; i<tokens.size(); i++) positions.put(tokens.get(i), i);
    }
    public int reused() { return reused; }
    private static long key(Token t) { return ((long)t.getLine()<<32) | (t.getColumn() & 0xffffffffL); }
    void save(Token start, Token last, BlockStatement tree) {
        Integer from = positions.get(start), to = positions.get(last);
        if (from != null && to != null && start.getLine()>0) blocks.put(key(start),new Range(from,to,tree));
    }
    BlockStatement lookup(BlockCache previous, TokenReader reader) {
        if (previous == null) return null;
        var start = reader.previous();
        var range = previous.blocks.get(key(start));
        if (range == null) return null;
        int pos = reader.getCurrentPosition()-1;
        for (int i=range.start; i<=range.end; i++,pos++) {
            if (pos >= reader.getTokens().size()) return null;
            var t = reader.getTokens().get(pos);
            var old = previous.tokens.get(i);
            if (key(t)!=key(old) || t.getType()!=old.getType() || !t.getLexeme().equals(old.getLexeme())) return null;
        }
        reader.setCurrentPosition(pos);
        save(start,reader.previous(),range.tree);
        reused++;
        return range.tree;
    }
    /** A change confined to block bodies cannot change other compilation units' bindings. */
    public List<String> surface() {
        var result = new ArrayList<String>();
        for (int i=0; i<tokens.size(); i++) {
            var token = tokens.get(i);
            var block = blocks.get(key(token));
            if (block == null) result.add(token.getLexeme());
            else { result.add("{}"); i = block.end; }
        }
        return result;
    }
}
