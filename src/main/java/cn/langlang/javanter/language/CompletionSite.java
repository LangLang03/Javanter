package cn.langlang.javanter.language;

import cn.langlang.javanter.analyzer.CursorScope;
import cn.langlang.javanter.ast.misc.CompilationUnit;
import cn.langlang.javanter.lexer.*;
import cn.langlang.javanter.parser.*;
import java.util.*;
import static cn.langlang.javanter.lexer.TokenType.*;

/** Replace the word under the caret with an identifier in a private parse only. */
record CompletionSite(String prefix, int start, int end, int importAt, boolean importing,
                      boolean member, boolean reference, String qualifier, CompilationUnit unit, CursorScope scope) {
    TypeEngine engine(Symbols project, String file) {
        if (scope != null) return scope.types();
        return new TypeEngine(project,unit,file,null,true,Collections.emptyMap());
    }
    static CompletionSite at(String text, int caret,Symbols project,String file,BlockCache previous) {
        if (caret <= 0 || caret > text.length()) return null;
        int start = caret, end = caret;
        while (start > 0 && Character.isJavaIdentifierPart(text.charAt(start-1))) start--;
        while (end < text.length() && Character.isJavaIdentifierPart(text.charAt(end))) end++;
        if (start == caret && text.charAt(caret-1) != '.' && !text.startsWith("::",caret-2)) return null;
        if (start < caret && !Character.isJavaIdentifierStart(text.charAt(start))) return null;
        String marker = "__jmini_cursor__";
        if (text.contains(marker)) marker += UUID.randomUUID().toString().replace("-","");
        String before = text.substring(0,start) + marker;
        List<Token> tokens;
        try { tokens = new Lexer(before + text.substring(end)).scanTokens(); }
        catch (Lexer.LexerException e) {
            try { tokens = new Lexer(before).scanTokens(); }
            catch (Lexer.LexerException incompleteLiteral) { return null; }
        }
        int hole = 0;
        while (hole < tokens.size() && !tokens.get(hole).getLexeme().equals(marker)) hole++;
        if (hole == tokens.size()) return null; // comment, character or string
        Token cursor = tokens.get(hole);
        boolean reference = hole > 0 && tokens.get(hole-1).getType() == COLONCOLON;
        boolean member = reference || hole > 0 && tokens.get(hole-1).getType() == DOT;
        int from = hole;
        if (member) while (from >= 2 && (from == hole || tokens.get(from-1).getType() == DOT)
                && tokens.get(from-2).getType() == IDENTIFIER) from -= 2;
        StringBuilder name = new StringBuilder();
        for (int i=from; i<hole-1; i++) name.append(tokens.get(i).getLexeme());
        int header = 0;
        while (header < hole && (tokens.get(header).getType() == IMPORT || tokens.get(header).getType() == PACKAGE)) {
            int next = header;
            while (next < hole && tokens.get(next).getType() != SEMICOLON) next++;
            if (next == hole) break;
            header = next+1;
        }
        boolean importing = header < hole && tokens.get(header).getType() == IMPORT;
        int importAt = 0;
        if (header > 0) {
            Token last = tokens.get(header-1);
            for (int line=1; line<last.getLine(); line++) importAt = text.indexOf('\n',importAt)+1;
            importAt += last.getColumn();
            if (importAt > start || text.charAt(importAt-1) != ';') importAt = -1;
        }
        ParsedSource parsed = importing ? null : parse(tokens,previous);
        if (parsed == null && !importing) {
            var terminated = new ArrayList<>(tokens);
            terminated.add(hole+1,new Token(SEMICOLON,";",null,0,0));
            parsed = parse(terminated,previous);
            if (parsed == null) parsed = closePrefix(tokens,hole);
        }
        CursorScope scope = parsed == null ? null : CursorScope.find(parsed,cursor,project,file);
        if (parsed == null) {
            var head = new ArrayList<>(tokens.subList(0,header));
            head.add(tokens.get(tokens.size()-1));
            parsed = parse(head,null);
        }
        return parsed == null ? null : new CompletionSite(text.substring(start,caret), start,end,importAt,
                importing,member,reference,name.toString(),parsed.unit(),scope);
    }

    private static ParsedSource parse(List<Token> tokens, BlockCache previous) {
        try { return new Parser(new ArrayList<>(tokens)).parseSource(previous,new BlockCache(tokens)); }
        catch (Parser.ParseError | IndexOutOfBoundsException e) { return null; }
    }

    private static ParsedSource closePrefix(List<Token> tokens, int hole) {
        var open = new ArrayDeque<TokenType>();
        var prefix = new ArrayList<>(tokens.subList(0,hole+1));
        for (Token token : prefix) switch (token.getType()) {
            case LPAREN -> open.push(RPAREN);
            case LBRACE -> open.push(RBRACE);
            case LBRACKET -> open.push(RBRACKET);
            case RPAREN, RBRACE, RBRACKET -> { if (!open.isEmpty()) open.pop(); }
            default -> { }
        }
        while (!open.isEmpty() && open.peek() != RBRACE) {
            var type = open.pop();
            prefix.add(new Token(type,type == RPAREN ? ")" : "]",null,0,0));
        }
        prefix.add(new Token(SEMICOLON,";",null,0,0));
        for (var type : open) prefix.add(new Token(type,"}",null,0,0));
        prefix.add(tokens.get(tokens.size()-1));
        // Ignore a broken preceding statement without relaxing real lint or execution.
        try { return new Parser(new ArrayList<>(prefix)).parseSource(); }
        catch (Parser.ParseError error) {
            int bad = prefix.indexOf(error.getToken());
            if (bad < 0 || bad >= hole) return null;
            int first = bad, last = bad;
            while (first > 0 && !boundary(prefix.get(first-1))) first--;
            while (last < hole && !boundary(prefix.get(last))) last++;
            if (last >= hole || prefix.get(last).getType() != SEMICOLON) return null;
            prefix.subList(first,last+1).clear();
            return parse(prefix,null);
        } catch (IndexOutOfBoundsException e) { return null; }
    }

    private static boolean boundary(Token token) {
        return token.getType() == SEMICOLON || token.getType() == LBRACE || token.getType() == RBRACE;
    }
}
