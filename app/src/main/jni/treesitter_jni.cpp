#include <jni.h>
#include <tree_sitter/api.h>

#include <algorithm>
#include <cctype>
#include <cstdint>
#include <cstring>
#include <cstdio>
#include <string>
#include <vector>

extern "C" {
const TSLanguage *tree_sitter_c(void);
const TSLanguage *tree_sitter_cpp(void);
const TSLanguage *tree_sitter_java(void);
const TSLanguage *tree_sitter_kotlin(void);
const TSLanguage *tree_sitter_python(void);
const TSLanguage *tree_sitter_javascript(void);
const TSLanguage *tree_sitter_typescript(void);
const TSLanguage *tree_sitter_tsx(void);
const TSLanguage *tree_sitter_c_sharp(void);
const TSLanguage *tree_sitter_go(void);
const TSLanguage *tree_sitter_rust(void);
const TSLanguage *tree_sitter_swift(void);
const TSLanguage *tree_sitter_php(void);
const TSLanguage *tree_sitter_ruby(void);
const TSLanguage *tree_sitter_bash(void);
const TSLanguage *tree_sitter_lua(void);
}

namespace {

enum LanguageId {
    LANG_C = 0,
    LANG_CPP = 1,
    LANG_JAVA = 2,
    LANG_KOTLIN = 3,
    LANG_PYTHON = 4,
    LANG_JAVASCRIPT = 5,
    LANG_TYPESCRIPT = 6,
    LANG_TSX = 7,
    LANG_CSHARP = 8,
    LANG_GO = 9,
    LANG_RUST = 10,
    LANG_SWIFT = 11,
    LANG_PHP = 12,
    LANG_RUBY = 13,
    LANG_BASH = 14,
    LANG_LUA = 15,
};

struct Symbol {
    std::string name;
    const char *kind;
    uint32_t line;
    int depth;
    std::string params;
};

struct Context {
    const char *src = nullptr;
    int lang = -1;
    std::vector<Symbol> symbols;
};

static bool is_null(TSNode node) {
    return ts_node_is_null(node);
}

static bool is_type(TSNode node, const char *t) {
    return !is_null(node) && std::strcmp(ts_node_type(node), t) == 0;
}

static TSNode field(TSNode node, const char *name) {
    if (is_null(node) || name == nullptr) return node;
    return ts_node_child_by_field_name(node, name, static_cast<uint32_t>(std::strlen(name)));
}

static std::string raw_text_from(TSNode node, const char *src) {
    if (is_null(node) || src == nullptr) return "";
    uint32_t start = ts_node_start_byte(node);
    uint32_t end = ts_node_end_byte(node);
    if (end <= start) return "";
    return std::string(src + start, end - start);
}

static std::string raw_text(TSNode node, const Context &ctx) {
    return raw_text_from(node, ctx.src);
}

static std::string clean_name(const std::string &raw) {
    std::string out;
    out.reserve(raw.size());
    bool space = false;
    for (unsigned char c : raw) {
        if (std::isspace(c)) {
            space = !out.empty();
            continue;
        }
        if (space) {
            out.push_back(' ');
            space = false;
        }
        out.push_back(static_cast<char>(c));
    }
    if (out.size() > 180) out.resize(180);
    return out;
}

static bool is_name_token(const char *t) {
    static const char *tokens[] = {
        "identifier", "field_identifier", "type_identifier",
        "namespace_identifier", "property_identifier",
        "private_property_identifier", "simple_identifier",
        "constant", "variable_name", "word", "operator_name",
        "destructor_name", "literal_operator_name", "name",
        "setter", "global", "variable", "escape_sequence"
    };
    for (const char *token : tokens) {
        if (std::strcmp(t, token) == 0) return true;
    }
    return false;
}

static std::string name_from_node(TSNode node, const Context &ctx, int guard = 0) {
    if (is_null(node) || guard > 12) return "";
    const char *t = ts_node_type(node);
    if (is_name_token(t)) return clean_name(raw_text(node, ctx));

    TSNode named = field(node, "name");
    if (!is_null(named)) {
        std::string value = name_from_node(named, ctx, guard + 1);
        if (!value.empty()) return value;
    }
    TSNode property = field(node, "property");
    if (!is_null(property)) {
        std::string value = name_from_node(property, ctx, guard + 1);
        if (!value.empty()) return value;
    }
    TSNode declarator = field(node, "declarator");
    if (!is_null(declarator)) {
        std::string value = name_from_node(declarator, ctx, guard + 1);
        if (!value.empty()) return value;
    }

    uint32_t count = ts_node_named_child_count(node);
    std::string last;
    for (uint32_t i = 0; i < count; i++) {
        TSNode child = ts_node_named_child(node, i);
        std::string value = name_from_node(child, ctx, guard + 1);
        if (!value.empty()) last = value;
    }
    return last;
}

static TSNode direct_child_of_type(TSNode node, const char *type) {
    if (is_null(node)) return node;
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        TSNode child = ts_node_named_child(node, i);
        if (is_type(child, type)) return child;
    }
    return TSNode{};
}

static bool contains_type(TSNode node, const char *type, int guard = 0) {
    if (is_null(node) || guard > 8) return false;
    if (is_type(node, type)) return true;
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        if (contains_type(ts_node_named_child(node, i), type, guard + 1)) return true;
    }
    return false;
}

static TSNode find_descendant_type(TSNode node, const char *type, int guard = 0) {
    if (is_null(node) || guard > 8) return node;
    if (is_type(node, type)) return node;
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        TSNode found = find_descendant_type(ts_node_named_child(node, i), type, guard + 1);
        if (!is_null(found)) return found;
    }
    return TSNode{};
}

static bool type_in_list(const char *t, const char *const *items, size_t count) {
    for (size_t i = 0; i < count; i++) {
        if (std::strcmp(t, items[i]) == 0) return true;
    }
    return false;
}

static TSNode find_parameter_container(TSNode callable, int lang) {
    if (is_null(callable)) return callable;
    TSNode params = field(callable, "parameters");
    if (!is_null(params)) return params;
    if (lang == LANG_C || lang == LANG_CPP) {
        TSNode declarator = field(callable, "declarator");
        if (is_null(declarator)) declarator = callable;
        TSNode fn = find_descendant_type(declarator, "function_declarator");
        if (!is_null(fn)) return field(fn, "parameters");
        return TSNode{};
    }
    if (lang == LANG_KOTLIN) {
        return direct_child_of_type(callable, "function_value_parameters");
    }
    if (lang == LANG_JAVA) {
        return direct_child_of_type(callable, "formal_parameters");
    }
    if (lang == LANG_JAVASCRIPT || lang == LANG_TYPESCRIPT || lang == LANG_TSX) {
        TSNode direct = direct_child_of_type(callable, "formal_parameters");
        if (!is_null(direct)) return direct;
        TSNode arrow = find_descendant_type(callable, "arrow_function");
        if (!is_null(arrow)) {
            TSNode arrowParams = direct_child_of_type(arrow, "formal_parameters");
            if (!is_null(arrowParams)) return arrowParams;
        }
        return TSNode{};
    }
    if (lang == LANG_CSHARP) return direct_child_of_type(callable, "parameter_list");
    if (lang == LANG_GO) return direct_child_of_type(callable, "parameter_list");
    if (lang == LANG_RUST) return direct_child_of_type(callable, "parameters");
    if (lang == LANG_PHP) return direct_child_of_type(callable, "formal_parameters");
    if (lang == LANG_RUBY) return direct_child_of_type(callable, "method_parameters");
    if (lang == LANG_LUA) return direct_child_of_type(callable, "parameters");
    if (lang == LANG_PYTHON) return direct_child_of_type(callable, "parameters");
    return TSNode{};
}

static bool is_parameter_node(TSNode node, int lang) {
    if (is_null(node)) return false;
    const char *t = ts_node_type(node);
    if (lang == LANG_C || lang == LANG_CPP) {
        static const char *const types[] = {"parameter_declaration",
            "optional_parameter_declaration", "variadic_parameter_declaration",
            "variadic_parameter"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_JAVA) {
        static const char *const types[] = {"formal_parameter", "spread_parameter"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_KOTLIN) return std::strcmp(t, "parameter") == 0;
    if (lang == LANG_PYTHON) {
        static const char *const types[] = {"identifier", "typed_parameter",
            "default_parameter", "typed_default_parameter", "list_splat_pattern",
            "dictionary_splat_pattern", "tuple_pattern"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_JAVASCRIPT || lang == LANG_TYPESCRIPT || lang == LANG_TSX) {
        static const char *const types[] = {"required_parameter", "optional_parameter",
            "identifier", "assignment_pattern", "rest_pattern", "object_pattern",
            "array_pattern"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_CSHARP || lang == LANG_SWIFT) {
        return std::strcmp(t, "parameter") == 0;
    }
    if (lang == LANG_GO) {
        static const char *const types[] = {"parameter_declaration",
            "variadic_parameter_declaration"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_RUST) {
        static const char *const types[] = {"parameter", "self_parameter",
            "variadic_parameter"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_PHP) {
        static const char *const types[] = {"simple_parameter", "variadic_parameter",
            "property_promotion_parameter"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_RUBY) {
        static const char *const types[] = {"identifier", "optional_parameter",
            "keyword_parameter", "splat_parameter", "hash_splat_parameter",
            "block_parameter", "forward_parameter", "destructured_parameter"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    if (lang == LANG_LUA) {
        static const char *const types[] = {"identifier", "vararg_expression"};
        return type_in_list(t, types, sizeof(types) / sizeof(types[0]));
    }
    return false;
}

static std::string strip_leading_colon(std::string value) {
    size_t start = 0;
    while (start < value.size() && std::isspace(static_cast<unsigned char>(value[start]))) {
        start++;
    }
    if (start < value.size() && value[start] == ':') start++;
    while (start < value.size() && std::isspace(static_cast<unsigned char>(value[start]))) {
        start++;
    }
    return clean_name(value.substr(start));
}

static std::string c_parameter_type(TSNode param, const Context &ctx) {
    std::string full = raw_text(param, ctx);
    TSNode defaultNode = field(param, "default_value");
    if (!is_null(defaultNode)) {
        uint32_t paramStart = ts_node_start_byte(param);
        uint32_t defaultStart = ts_node_start_byte(defaultNode);
        if (defaultStart > paramStart && defaultStart - paramStart <= full.size()) {
            full = full.substr(0, defaultStart - paramStart);
        }
        while (!full.empty()) {
            char c = full.back();
            if (std::isspace(static_cast<unsigned char>(c)) || c == '=') full.pop_back();
            else break;
        }
    }
    TSNode declarator = field(param, "declarator");
    if (!is_null(declarator)) {
        std::string name = name_from_node(declarator, ctx);
        if (!name.empty()) {
            size_t pos = full.rfind(name);
            if (pos != std::string::npos) full.erase(pos, name.size());
        }
    }
    return clean_name(full);
}

static std::string parameter_type_text(TSNode param, int lang, const Context &ctx) {
    if (is_null(param)) return "";
    const char *t = ts_node_type(param);
    if (lang == LANG_C || lang == LANG_CPP) return c_parameter_type(param, ctx);
    if (lang == LANG_JAVA) {
        TSNode type = field(param, "type");
        if (!is_null(type)) return clean_name(raw_text(type, ctx));
        if (std::strcmp(t, "spread_parameter") == 0) {
            uint32_t count = ts_node_named_child_count(param);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(param, i);
                const char *ct = ts_node_type(child);
                if (std::strcmp(ct, "modifiers") == 0
                        || std::strcmp(ct, "annotation") == 0
                        || std::strcmp(ct, "marker_annotation") == 0
                        || std::strcmp(ct, "variable_declarator") == 0) continue;
                std::string value = clean_name(raw_text(child, ctx));
                if (!value.empty()) return value + "...";
            }
        }
        return "";
    }
    if (lang == LANG_KOTLIN) {
        uint32_t count = ts_node_named_child_count(param);
        for (uint32_t i = 0; i < count; i++) {
            TSNode child = ts_node_named_child(param, i);
            const char *ct = ts_node_type(child);
            if (std::strcmp(ct, "simple_identifier") == 0
                    || std::strcmp(ct, "parameter_modifiers") == 0
                    || std::strcmp(ct, "modifiers") == 0
                    || std::strcmp(ct, "annotation") == 0
                    || std::strcmp(ct, "binding_pattern_kind") == 0) continue;
            std::string value = clean_name(raw_text(child, ctx));
            if (!value.empty()) return value;
        }
        return name_from_node(direct_child_of_type(param, "simple_identifier"), ctx);
    }
    if (lang == LANG_PYTHON) {
        if (std::strcmp(t, "typed_parameter") == 0
                || std::strcmp(t, "typed_default_parameter") == 0) {
            TSNode type = field(param, "type");
            if (!is_null(type)) return clean_name(raw_text(type, ctx));
        }
        if (std::strcmp(t, "default_parameter") == 0) {
            TSNode name = field(param, "name");
            if (!is_null(name)) return clean_name(raw_text(name, ctx));
        }
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_JAVASCRIPT || lang == LANG_TYPESCRIPT || lang == LANG_TSX) {
        if (std::strcmp(t, "required_parameter") == 0
                || std::strcmp(t, "optional_parameter") == 0) {
            TSNode type = field(param, "type");
            if (!is_null(type)) {
                std::string value = strip_leading_colon(raw_text(type, ctx));
                if (!value.empty()) return value;
            }
            TSNode name = field(param, "name");
            if (!is_null(name)) return clean_name(raw_text(name, ctx));
        }
        if (std::strcmp(t, "assignment_pattern") == 0) {
            TSNode left = field(param, "left");
            if (!is_null(left)) return clean_name(raw_text(left, ctx));
        }
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_CSHARP) {
        TSNode type = field(param, "type");
        return is_null(type) ? "" : clean_name(raw_text(type, ctx));
    }
    if (lang == LANG_GO) {
        TSNode type = field(param, "type");
        if (!is_null(type)) {
            std::string value = clean_name(raw_text(type, ctx));
            if (std::strcmp(t, "variadic_parameter_declaration") == 0
                    && !value.empty() && value.rfind("...", 0) != 0) {
                value = "..." + value;
            }
            return value;
        }
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_RUST) {
        if (std::strcmp(t, "self_parameter") == 0) {
            return clean_name(raw_text(param, ctx));
        }
        TSNode type = field(param, "type");
        if (!is_null(type)) return clean_name(raw_text(type, ctx));
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_SWIFT) {
        TSNode type = field(param, "type");
        if (!is_null(type)) return clean_name(raw_text(type, ctx));
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_PHP) {
        TSNode type = field(param, "type");
        if (!is_null(type)) return clean_name(raw_text(type, ctx));
        TSNode name = field(param, "name");
        if (!is_null(name)) return clean_name(raw_text(name, ctx));
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_RUBY) {
        TSNode name = field(param, "name");
        if (!is_null(name)) return clean_name(raw_text(name, ctx));
        return clean_name(raw_text(param, ctx));
    }
    if (lang == LANG_LUA) {
        return clean_name(raw_text(param, ctx));
    }
    return "";
}

static std::string extract_params(TSNode callable, int lang, const Context &ctx) {
    if (is_null(callable) || lang == LANG_BASH) return "";
    std::vector<std::string> values;
    if (lang == LANG_SWIFT) {
        uint32_t count = ts_node_named_child_count(callable);
        for (uint32_t i = 0; i < count; i++) {
            TSNode child = ts_node_named_child(callable, i);
            if (!is_type(child, "parameter")) continue;
            std::string value = parameter_type_text(child, lang, ctx);
            if (!value.empty()) values.push_back(value);
        }
    } else {
        TSNode container = find_parameter_container(callable, lang);
        if (is_null(container)) return "";
        uint32_t count = ts_node_named_child_count(container);
        for (uint32_t i = 0; i < count; i++) {
            TSNode child = ts_node_named_child(container, i);
            if (!is_parameter_node(child, lang)) continue;
            std::string value = parameter_type_text(child, lang, ctx);
            if (!value.empty() && !(values.empty() && value == "void")) {
                values.push_back(value);
            }
        }
    }
    std::string out;
    for (const std::string &value : values) {
        if (out.size() + value.size() + 2 > 160) {
            if (!out.empty()) out += "...";
            break;
        }
        if (!out.empty()) out += ", ";
        out += value;
    }
    if (out == "void") return "";
    return out;
}

static void emit(Context &ctx, const std::string &name, const char *kind,
                 TSNode node, int depth, const std::string &params = std::string()) {
    if (name.empty()) return;
    Symbol symbol;
    symbol.name = name;
    symbol.kind = kind;
    symbol.line = ts_node_start_point(node).row + 1;
    symbol.depth = depth < 0 ? 0 : depth;
    symbol.params = params;
    ctx.symbols.push_back(std::move(symbol));
}

static void visit(TSNode node, Context &ctx, int depth, bool insideTypeBody);

static void visitChildren(TSNode node, Context &ctx, int depth, bool insideTypeBody) {
    if (is_null(node)) return;
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        visit(ts_node_named_child(node, i), ctx, depth, insideTypeBody);
    }
}

static void visitBodyField(TSNode node, const char *fieldName, Context &ctx,
                           int depth, bool insideTypeBody) {
    TSNode body = field(node, fieldName);
    if (!is_null(body)) visitChildren(body, ctx, depth + 1, insideTypeBody);
}

static const bool kTransparentTypes(const char *t) {
    static const char *names[] = {
        "declaration_list", "class_body", "interface_body", "enum_body",
        "enum_body_declarations", "enum_declaration_list",
        "enum_member_declaration_list", "field_declaration_list",
        "ordered_field_declaration_list", "body_statement",
        "compound_statement", "block", "statement_block", "protocol_body",
        "template_declaration", "decorated_definition", "export_statement",
        "ambient_declaration", "linkage_specification", "preproc_if",
        "preproc_ifdef", "preproc_else", "preproc_elif", "preproc_elifdef",
        "lexical_declaration", "variable_declaration", "namespace",
        "struct_type", "interface_type", "object_type"
    };
    for (const char *name : names) {
        if (std::strcmp(t, name) == 0) return true;
    }
    return false;
}

static void emitTypeAndBody(TSNode node, Context &ctx, int depth, const char *kind,
                            const char *bodyField = "body", bool bodyIsType = true) {
    std::string name = name_from_node(field(node, "name"), ctx);
    if (name.empty()) name = name_from_node(node, ctx);
    if (name.empty()) return;
    emit(ctx, name, kind, node, depth);
    if (bodyField != nullptr) visitBodyField(node, bodyField, ctx, depth, bodyIsType);
}

static void visit(TSNode node, Context &ctx, int depth, bool insideTypeBody) {
    if (is_null(node) || depth > 80) return;
    const char *t = ts_node_type(node);
    const int lang = ctx.lang;

    if (kTransparentTypes(t)) {
        // Some wrapper types also carry members in a nested body field.
        TSNode body = field(node, "body");
        if (!is_null(body) && std::strcmp(t, "namespace") != 0) {
            visitChildren(body, ctx, depth, insideTypeBody);
        } else {
            visitChildren(node, ctx, depth, insideTypeBody);
        }
        return;
    }

    // C and C++
    if (lang == LANG_C || lang == LANG_CPP) {
        if (std::strcmp(t, "function_definition") == 0) {
            std::string name = name_from_node(field(node, "declarator"), ctx);
            emit(ctx, name, "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "struct_specifier") == 0
                || std::strcmp(t, "union_specifier") == 0
                || (lang == LANG_CPP && std::strcmp(t, "class_specifier") == 0)) {
            TSNode body = field(node, "body");
            if (!is_null(body)) emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "enum_specifier") == 0) {
            TSNode body = field(node, "body");
            if (!is_null(body)) emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "enumerator") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "field", node, depth);
            return;
        }
        if (lang == LANG_CPP && std::strcmp(t, "namespace_definition") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            if (name.empty()) name = "(anonymous)";
            emit(ctx, name, "namespace", node, depth);
            visitBodyField(node, "body", ctx, depth, false);
            return;
        }
        if (std::strcmp(t, "type_definition") == 0) {
            TSNode spec = TSNode{};
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                const char *ct = ts_node_type(child);
                if (std::strcmp(ct, "struct_specifier") == 0
                        || std::strcmp(ct, "union_specifier") == 0
                        || std::strcmp(ct, "enum_specifier") == 0) {
                    spec = child;
                    break;
                }
            }
            if (!is_null(spec) && !is_null(field(spec, "body"))
                    && is_null(field(spec, "name"))) {
                std::string name = name_from_node(field(node, "declarator"), ctx);
                emit(ctx, name, "type", node, depth);
                visitChildren(field(spec, "body"), ctx, depth + 1, true);
                return;
            }
            visitChildren(node, ctx, depth, insideTypeBody);
            return;
        }
        if (std::strcmp(t, "field_declaration") == 0) {
            if (!insideTypeBody) return;
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                const char *ct = ts_node_type(child);
                if ((std::strcmp(ct, "struct_specifier") == 0
                        || std::strcmp(ct, "union_specifier") == 0
                        || (lang == LANG_CPP && std::strcmp(ct, "class_specifier") == 0)
                        || std::strcmp(ct, "enum_specifier") == 0)
                        && !is_null(field(child, "body"))) {
                    visit(child, ctx, depth, insideTypeBody);
                }
                const char *fieldName = ts_node_field_name_for_named_child(node, i);
                if (fieldName == nullptr || std::strcmp(fieldName, "declarator") != 0) {
                    continue;
                }
                std::string name = name_from_node(child, ctx);
                bool method = contains_type(child, "function_declarator");
                emit(ctx, name, method ? "method" : "field", node, depth,
                 method ? extract_params(node, lang, ctx) : std::string());
            }
            return;
        }
        if (std::strcmp(t, "declaration") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                const char *ct = ts_node_type(child);
                if (std::strcmp(ct, "struct_specifier") == 0
                        || std::strcmp(ct, "union_specifier") == 0
                        || (lang == LANG_CPP && std::strcmp(ct, "class_specifier") == 0)
                        || std::strcmp(ct, "enum_specifier") == 0) {
                    if (!is_null(field(child, "body"))) {
                        visit(child, ctx, depth, insideTypeBody);
                    }
                }
                const char *fieldName = ts_node_field_name_for_named_child(node, i);
                if (fieldName == nullptr || std::strcmp(fieldName, "declarator") != 0) {
                    continue;
                }
                if (contains_type(child, "function_declarator")) {
                    emit(ctx, name_from_node(child, ctx), "method", node, depth,
                         extract_params(child, lang, ctx));
                }
            }
            return;
        }
        if (std::strcmp(t, "preproc_def") == 0
                || std::strcmp(t, "preproc_function_def") == 0) {
            return;
        }
        // Other C/C++ nodes are not containers we need to descend into.
        return;
    }

    // Java
    if (lang == LANG_JAVA) {
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "interface_declaration") == 0
                || std::strcmp(t, "enum_declaration") == 0
                || std::strcmp(t, "record_declaration") == 0
                || std::strcmp(t, "annotation_type_declaration") == 0) {
            emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "method_declaration") == 0
                || std::strcmp(t, "constructor_declaration") == 0
                || std::strcmp(t, "compact_constructor_declaration") == 0
                || std::strcmp(t, "annotation_type_element_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "field_declaration") == 0
                || std::strcmp(t, "constant_declaration") == 0) {
            if (!insideTypeBody) return;
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (is_type(child, "variable_declarator")) {
                    emit(ctx, name_from_node(field(child, "name"), ctx),
                         "field", child, depth);
                }
            }
            return;
        }
        if (std::strcmp(t, "enum_constant") == 0) {
            if (insideTypeBody) {
                emit(ctx, name_from_node(field(node, "name"), ctx),
                     "field", node, depth);
            }
            return;
        }
        return;
    }

    // Kotlin
    if (lang == LANG_KOTLIN) {
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "object_declaration") == 0
                || std::strcmp(t, "companion_object") == 0) {
            std::string name = name_from_node(direct_child_of_type(node, "type_identifier"), ctx);
            if (name.empty() && std::strcmp(t, "companion_object") == 0) name = "companion";
            emit(ctx, name, "type", node, depth);
            TSNode primary = direct_child_of_type(node, "primary_constructor");
            if (!is_null(primary)) {
                uint32_t pcount = ts_node_named_child_count(primary);
                for (uint32_t i = 0; i < pcount; i++) {
                    TSNode param = ts_node_named_child(primary, i);
                    if (!is_type(param, "class_parameter")) continue;
                    TSNode kindNode = direct_child_of_type(param, "binding_pattern_kind");
                    if (is_null(kindNode)) continue;
                    emit(ctx, name_from_node(direct_child_of_type(param, "simple_identifier"), ctx),
                         "field", param, depth + 1);
                }
            }
            TSNode body = direct_child_of_type(node, "class_body");
            if (is_null(body)) body = direct_child_of_type(node, "enum_class_body");
            if (!is_null(body)) visitChildren(body, ctx, depth + 1, true);
            return;
        }
        if (std::strcmp(t, "function_declaration") == 0) {
            std::string name = name_from_node(direct_child_of_type(node, "simple_identifier"), ctx);
            emit(ctx, name, "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "property_declaration") == 0) {
            TSNode nameNode = direct_child_of_type(node, "simple_identifier");
            if (is_null(nameNode)) {
                TSNode variable = direct_child_of_type(node, "variable_declaration");
                if (!is_null(variable)) {
                    nameNode = direct_child_of_type(variable, "simple_identifier");
                }
            }
            std::string name = name_from_node(nameNode, ctx);
            emit(ctx, name, "field", node, depth);
            return;
        }
        if (std::strcmp(t, "secondary_constructor") == 0) {
            emit(ctx, "constructor", "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "type_alias") == 0) {
            std::string name = name_from_node(direct_child_of_type(node, "type_identifier"), ctx);
            emit(ctx, name, "type", node, depth);
            return;
        }
        return;
    }

    // Python
    if (lang == LANG_PYTHON) {
        if (std::strcmp(t, "class_definition") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "type", node, depth);
            visitBodyField(node, "body", ctx, depth, true);
            return;
        }
        if (std::strcmp(t, "function_definition") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if ((std::strcmp(t, "expression_statement") == 0
                || std::strcmp(t, "assignment") == 0) && insideTypeBody) {
            TSNode assignment = std::strcmp(t, "assignment") == 0
                    ? node : direct_child_of_type(node, "assignment");
            if (!is_null(assignment)) {
                TSNode left = field(assignment, "left");
                if (is_type(left, "identifier")) {
                    emit(ctx, clean_name(raw_text(left, ctx)), "field", assignment, depth);
                } else if (!is_null(left)) {
                    uint32_t count = ts_node_named_child_count(left);
                    for (uint32_t i = 0; i < count; i++) {
                        TSNode child = ts_node_named_child(left, i);
                        if (is_type(child, "identifier")) {
                            emit(ctx, clean_name(raw_text(child, ctx)), "field",
                                 child, depth);
                        }
                    }
                }
            }
            return;
        }
        return;
    }

    // JavaScript / TypeScript / TSX
    if (lang == LANG_JAVASCRIPT || lang == LANG_TYPESCRIPT || lang == LANG_TSX) {
        if (std::strcmp(t, "expression_statement") == 0) {
            visitChildren(node, ctx, depth, insideTypeBody);
            return;
        }
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "abstract_class_declaration") == 0
                || std::strcmp(t, "interface_declaration") == 0
                || std::strcmp(t, "enum_declaration") == 0
                || std::strcmp(t, "type_alias_declaration") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "type", node, depth);
            if (std::strcmp(t, "enum_declaration") == 0) {
                TSNode body = field(node, "body");
                if (!is_null(body)) {
                    uint32_t count = ts_node_named_child_count(body);
                    for (uint32_t i = 0; i < count; i++) {
                        TSNode child = ts_node_named_child(body, i);
                        if (is_type(child, "enum_assignment")) {
                            emit(ctx, name_from_node(field(child, "name"), ctx),
                                 "field", child, depth + 1);
                        } else if (is_type(child, "property_identifier")
                                || is_type(child, "string")) {
                            emit(ctx, clean_name(raw_text(child, ctx)),
                                 "field", child, depth + 1);
                        }
                    }
                }
            } else if (std::strcmp(t, "type_alias_declaration") == 0) {
                TSNode value = field(node, "value");
                if (!is_null(value)) visitChildren(value, ctx, depth + 1, true);
            } else {
                visitBodyField(node, "body", ctx, depth, true);
            }
            return;
        }
        if (std::strcmp(t, "internal_module") == 0
                || std::strcmp(t, "module") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "namespace", node, depth);
            visitBodyField(node, "body", ctx, depth, false);
            return;
        }
        if (std::strcmp(t, "function_declaration") == 0
                || std::strcmp(t, "generator_function_declaration") == 0
                || std::strcmp(t, "function_signature") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "method_definition") == 0
                || std::strcmp(t, "method_signature") == 0
                || std::strcmp(t, "abstract_method_signature") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "field_definition") == 0
                || std::strcmp(t, "public_field_definition") == 0
                || std::strcmp(t, "property_signature") == 0) {
            std::string name = name_from_node(field(node, "property"), ctx);
            if (name.empty()) name = name_from_node(field(node, "name"), ctx);
            if (name.empty()) {
                name = name_from_node(direct_child_of_type(node, "property_identifier"), ctx);
            }
            if (name.empty()) {
                name = name_from_node(direct_child_of_type(node, "private_property_identifier"), ctx);
            }
            TSNode value = field(node, "value");
            bool method = !is_null(value)
                    && (is_type(value, "arrow_function")
                        || is_type(value, "function_expression")
                        || is_type(value, "generator_function"));
            if (!method) {
                uint32_t count = ts_node_named_child_count(node);
                for (uint32_t i = 0; i < count; i++) {
                    TSNode child = ts_node_named_child(node, i);
                    if (is_type(child, "arrow_function")
                            || is_type(child, "function_expression")
                            || is_type(child, "generator_function")) {
                        method = true;
                        break;
                    }
                }
            }
            emit(ctx, name, method ? "method" : "field", node, depth,
                 method ? extract_params(node, lang, ctx) : std::string());
            return;
        }
        if (std::strcmp(t, "variable_declarator") == 0) {
            TSNode value = field(node, "value");
            if (!is_null(value)
                    && (is_type(value, "arrow_function")
                        || is_type(value, "function_expression")
                        || is_type(value, "generator_function"))) {
                std::string name = name_from_node(field(node, "name"), ctx);
                emit(ctx, name, "method", node, depth, extract_params(node, lang, ctx));
            }
            return;
        }
        return;
    }

    // C#
    if (lang == LANG_CSHARP) {
        if (std::strcmp(t, "namespace_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "namespace", node, depth);
            visitBodyField(node, "body", ctx, depth, false);
            return;
        }
        if (std::strcmp(t, "file_scoped_namespace_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "namespace", node, depth);
            visitChildren(node, ctx, depth + 1, false);
            return;
        }
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "struct_declaration") == 0
                || std::strcmp(t, "interface_declaration") == 0
                || std::strcmp(t, "enum_declaration") == 0
                || std::strcmp(t, "record_declaration") == 0
                || std::strcmp(t, "delegate_declaration") == 0) {
            emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "method_declaration") == 0
                || std::strcmp(t, "constructor_declaration") == 0
                || std::strcmp(t, "destructor_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "operator_declaration") == 0) {
            std::string op = clean_name(raw_text(field(node, "operator"), ctx));
            emit(ctx, "operator" + op, "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "conversion_operator_declaration") == 0) {
            emit(ctx, "operator", "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "property_declaration") == 0
                || std::strcmp(t, "event_declaration") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "field", node, depth);
            return;
        }
        if (std::strcmp(t, "field_declaration") == 0
                || std::strcmp(t, "event_field_declaration") == 0) {
            if (!insideTypeBody) return;
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (!is_type(child, "variable_declaration")) continue;
                uint32_t vars = ts_node_named_child_count(child);
                for (uint32_t j = 0; j < vars; j++) {
                    TSNode var = ts_node_named_child(child, j);
                    if (is_type(var, "variable_declarator")) {
                        emit(ctx, name_from_node(field(var, "name"), ctx),
                             "field", var, depth);
                    }
                }
            }
            return;
        }
        if (std::strcmp(t, "enum_member_declaration") == 0) {
            if (insideTypeBody) {
                emit(ctx, name_from_node(field(node, "name"), ctx),
                     "field", node, depth);
            }
            return;
        }
        return;
    }

    // Go
    if (lang == LANG_GO) {
        if (std::strcmp(t, "type_declaration") == 0) {
            visitChildren(node, ctx, depth, insideTypeBody);
            return;
        }
        if (std::strcmp(t, "type_spec") == 0 || std::strcmp(t, "type_alias") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "type", node, depth);
            TSNode typeNode = field(node, "type");
            if (!is_null(typeNode) && (is_type(typeNode, "struct_type")
                    || is_type(typeNode, "interface_type"))) {
                visitChildren(typeNode, ctx, depth + 1, true);
            }
            return;
        }
        if (std::strcmp(t, "function_declaration") == 0
                || std::strcmp(t, "method_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "method_elem") == 0 || std::strcmp(t, "method_spec") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "field_declaration") == 0) {
            if (!insideTypeBody) return;
            bool any = false;
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (is_type(child, "field_identifier")) {
                    emit(ctx, clean_name(raw_text(child, ctx)), "field", child, depth);
                    any = true;
                }
            }
            if (!any) {
                emit(ctx, name_from_node(field(node, "name"), ctx), "field", node, depth);
            }
            return;
        }
        return;
    }

    // Rust
    if (lang == LANG_RUST) {
        if (std::strcmp(t, "struct_item") == 0
                || std::strcmp(t, "union_item") == 0
                || std::strcmp(t, "enum_item") == 0
                || std::strcmp(t, "trait_item") == 0
                || std::strcmp(t, "type_item") == 0) {
            emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "impl_item") == 0) {
            std::string name = clean_name(raw_text(field(node, "type"), ctx));
            emit(ctx, name, "impl", node, depth);
            visitBodyField(node, "body", ctx, depth, true);
            return;
        }
        if (std::strcmp(t, "mod_item") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "namespace", node, depth);
            visitBodyField(node, "body", ctx, depth, false);
            return;
        }
        if (std::strcmp(t, "function_item") == 0
                || std::strcmp(t, "function_signature_item") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            if (name.empty()) name = clean_name(raw_text(direct_child_of_type(node, "identifier"), ctx));
            emit(ctx, name, "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "field_declaration") == 0
                || std::strcmp(t, "const_item") == 0
                || std::strcmp(t, "static_item") == 0) {
            if (!insideTypeBody) return;
            emit(ctx, name_from_node(field(node, "name"), ctx), "field", node, depth);
            return;
        }
        if (std::strcmp(t, "enum_variant") == 0) {
            if (insideTypeBody) {
                emit(ctx, name_from_node(field(node, "name"), ctx),
                     "field", node, depth);
            }
            return;
        }
        if (std::strcmp(t, "associated_type") == 0) {
            if (insideTypeBody) {
                emit(ctx, name_from_node(field(node, "name"), ctx),
                     "type", node, depth);
            }
            return;
        }
        return;
    }

    // Swift
    if (lang == LANG_SWIFT) {
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "protocol_declaration") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "type", node, depth);
            visitBodyField(node, "body", ctx, depth, true);
            return;
        }
        if (std::strcmp(t, "function_declaration") == 0
                || std::strcmp(t, "protocol_function_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "init_declaration") == 0) {
            emit(ctx, "init", "method", node, depth, extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "deinit_declaration") == 0) {
            emit(ctx, "deinit", "method", node, depth);
            return;
        }
        if (std::strcmp(t, "property_declaration") == 0
                || std::strcmp(t, "protocol_property_declaration") == 0) {
            std::string name = name_from_node(field(node, "name"), ctx);
            emit(ctx, name, "field", node, depth);
            return;
        }
        if (std::strcmp(t, "typealias_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "type", node, depth);
            return;
        }
        if (std::strcmp(t, "associatedtype_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "type", node, depth);
            return;
        }
        if (std::strcmp(t, "enum_entry") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (is_type(child, "simple_identifier")) {
                    emit(ctx, clean_name(raw_text(child, ctx)), "field", child, depth);
                }
            }
            return;
        }
        return;
    }

    // PHP
    if (lang == LANG_PHP) {
        if (std::strcmp(t, "class_declaration") == 0
                || std::strcmp(t, "interface_declaration") == 0
                || std::strcmp(t, "trait_declaration") == 0
                || std::strcmp(t, "enum_declaration") == 0) {
            emitTypeAndBody(node, ctx, depth, "type");
            return;
        }
        if (std::strcmp(t, "namespace_definition") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "namespace", node, depth);
            visitBodyField(node, "body", ctx, depth, false);
            return;
        }
        if (std::strcmp(t, "method_declaration") == 0
                || std::strcmp(t, "function_definition") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "property_declaration") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (is_type(child, "property_element")) {
                    emit(ctx, name_from_node(field(child, "name"), ctx),
                         "field", child, depth);
                }
            }
            return;
        }
        if (std::strcmp(t, "const_declaration") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (!is_type(child, "const_element")) continue;
                TSNode nameNode = direct_child_of_type(child, "name");
                std::string name = name_from_node(nameNode, ctx);
                if (name.empty()) name = name_from_node(child, ctx);
                emit(ctx, name, "field", child, depth);
            }
            return;
        }
        if (std::strcmp(t, "enum_case") == 0) {
            if (insideTypeBody) {
                emit(ctx, name_from_node(field(node, "name"), ctx),
                     "field", node, depth);
            }
            return;
        }
        return;
    }

    // Ruby
    if (lang == LANG_RUBY) {
        if (std::strcmp(t, "class") == 0 || std::strcmp(t, "module") == 0) {
            TSNode nameNode = direct_child_of_type(node, "constant");
            if (is_null(nameNode)) {
                TSNode scoped = direct_child_of_type(node, "scope_resolution");
                nameNode = scoped;
            }
            std::string name = clean_name(raw_text(nameNode, ctx));
            emit(ctx, name, std::strcmp(t, "module") == 0 ? "namespace" : "type",
                 node, depth);
            TSNode body = direct_child_of_type(node, "body_statement");
            if (!is_null(body)) visitChildren(body, ctx, depth + 1, true);
            return;
        }
        if (std::strcmp(t, "method") == 0 || std::strcmp(t, "singleton_method") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "assignment") == 0 && insideTypeBody) {
            TSNode left = field(node, "left");
            if (is_type(left, "instance_variable") || is_type(left, "class_variable")) {
                emit(ctx, clean_name(raw_text(left, ctx)), "field", node, depth);
            }
            return;
        }
        return;
    }

    // Bash
    if (lang == LANG_BASH) {
        if (std::strcmp(t, "function_definition") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        return;
    }

    // Lua
    if (lang == LANG_LUA) {
        if (std::strcmp(t, "function_declaration") == 0) {
            emit(ctx, name_from_node(field(node, "name"), ctx), "method", node, depth,
                 extract_params(node, lang, ctx));
            return;
        }
        if (std::strcmp(t, "variable_declaration") == 0
                || std::strcmp(t, "assignment_statement") == 0) {
            TSNode vars = field(node, "name");
            TSNode expr = TSNode{};
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                if (is_type(child, "variable_list") || is_type(child, "expression_list")) {
                    if (is_type(child, "variable_list") && is_null(vars)) vars = child;
                    if (is_type(child, "expression_list")) expr = child;
                }
            }
            bool isFunction = !is_null(expr) && contains_type(expr, "function_definition");
            if (!isFunction) {
                if (std::strcmp(t, "variable_declaration") == 0) {
                    TSNode assignment = direct_child_of_type(node, "assignment_statement");
                    if (!is_null(assignment)) {
                        return visitChildren(assignment, ctx, depth, insideTypeBody);
                    }
                }
                return;
            }
            uint32_t vcount = is_null(vars) ? 0 : ts_node_named_child_count(vars);
            for (uint32_t i = 0; i < vcount; i++) {
                TSNode v = ts_node_named_child(vars, i);
                emit(ctx, clean_name(raw_text(v, ctx)), "method", node, depth);
            }
            return;
        }
        return;
    }
}

static void append_json_string(std::string &out, const std::string &value) {
    out.push_back('"');
    for (unsigned char c : value) {
        switch (c) {
            case '"': out += "\\\""; break;
            case '\\': out += "\\\\"; break;
            case '\b': out += "\\b"; break;
            case '\f': out += "\\f"; break;
            case '\n': out += "\\n"; break;
            case '\r': out += "\\r"; break;
            case '\t': out += "\\t"; break;
            default:
                if (c < 0x20) {
                    char buf[8];
                    std::snprintf(buf, sizeof(buf), "\\u%04x", c);
                    out += buf;
                } else {
                    out.push_back(static_cast<char>(c));
                }
        }
    }
    out.push_back('"');
}

static const TSLanguage *language_for(int id) {
    switch (id) {
        case LANG_C: return tree_sitter_c();
        case LANG_CPP: return tree_sitter_cpp();
        case LANG_JAVA: return tree_sitter_java();
        case LANG_KOTLIN: return tree_sitter_kotlin();
        case LANG_PYTHON: return tree_sitter_python();
        case LANG_JAVASCRIPT: return tree_sitter_javascript();
        case LANG_TYPESCRIPT: return tree_sitter_typescript();
        case LANG_TSX: return tree_sitter_tsx();
        case LANG_CSHARP: return tree_sitter_c_sharp();
        case LANG_GO: return tree_sitter_go();
        case LANG_RUST: return tree_sitter_rust();
        case LANG_SWIFT: return tree_sitter_swift();
        case LANG_PHP: return tree_sitter_php();
        case LANG_RUBY: return tree_sitter_ruby();
        case LANG_BASH: return tree_sitter_bash();
        case LANG_LUA: return tree_sitter_lua();
        default: return nullptr;
    }
}

static std::string parse_outline(const char *source, size_t length, int languageId) {
    const TSLanguage *language = language_for(languageId);
    if (language == nullptr) return "[]";
    TSParser *parser = ts_parser_new();
    if (parser == nullptr) return "[]";
    if (!ts_parser_set_language(parser, language)) {
        ts_parser_delete(parser);
        return "[]";
    }
    TSTree *tree = ts_parser_parse_string(parser, nullptr, source,
                                          static_cast<uint32_t>(length));
    if (tree == nullptr) {
        ts_parser_delete(parser);
        return "[]";
    }
    Context ctx;
    ctx.src = source;
    ctx.lang = languageId;
    TSNode root = ts_tree_root_node(tree);
    visitChildren(root, ctx, 0, false);

    std::string out;
    out.reserve(ctx.symbols.size() * 48 + 2);
    out.push_back('[');
    bool first = true;
    for (const Symbol &symbol : ctx.symbols) {
        if (!first) out.push_back(',');
        first = false;
        out += "{\"name\":";
        append_json_string(out, symbol.name);
        out += ",\"kind\":";
        append_json_string(out, symbol.kind);
        out += ",\"line\":";
        out += std::to_string(symbol.line);
        out += ",\"depth\":";
        out += std::to_string(symbol.depth);
        out += ",\"params\":";
        append_json_string(out, symbol.params);
        out.push_back('}');
    }
    out.push_back(']');
    ts_tree_delete(tree);
    ts_parser_delete(parser);
    return out;
}

struct ImportContext {
    const char *src = nullptr;
    int lang = -1;
    std::vector<std::string> imports;
};

static std::string trim_import(std::string value) {
    size_t start = 0;
    while (start < value.size() && std::isspace(static_cast<unsigned char>(value[start]))) {
        start++;
    }
    size_t end = value.size();
    while (end > start && std::isspace(static_cast<unsigned char>(value[end - 1]))) {
        end--;
    }
    std::string out = value.substr(start, end - start);
    if (out.size() >= 2) {
        char first = out.front();
        char last = out.back();
        if ((first == '"' && last == '"') || (first == '\'' && last == '\'')
                || (first == '<' && last == '>') || (first == '`' && last == '`')) {
            out = out.substr(1, out.size() - 2);
        }
    }
    if (out.size() > 4096) out.clear();
    for (char c : out) {
        if (c == '\0') return "";
    }
    return out;
}

static void add_import_value(ImportContext &ctx, const std::string &raw) {
    std::string value = trim_import(raw);
    if (value.empty()) return;
    for (const std::string &existing : ctx.imports) {
        if (existing == value) return;
    }
    if (ctx.imports.size() < 200) ctx.imports.push_back(value);
}

static std::string first_import_string(TSNode node, const ImportContext &ctx) {
    if (is_null(node)) return "";
    if (is_type(node, "string") || is_type(node, "string_literal")
            || is_type(node, "encapsed_string") || is_type(node, "interpreted_string_literal")
            || is_type(node, "raw_string_literal")) {
        return raw_text_from(node, ctx.src);
    }
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        std::string value = first_import_string(ts_node_named_child(node, i), ctx);
        if (!value.empty()) return value;
    }
    return "";
}

static void collect_import_strings(TSNode node, const ImportContext &ctx,
                                   std::vector<std::string> &out) {
    if (is_null(node)) return;
    if (is_type(node, "string") || is_type(node, "string_literal")
            || is_type(node, "encapsed_string") || is_type(node, "interpreted_string_literal")
            || is_type(node, "raw_string_literal")) {
        out.push_back(raw_text_from(node, ctx.src));
        return;
    }
    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        collect_import_strings(ts_node_named_child(node, i), ctx, out);
    }
}

static void visit_imports(TSNode node, ImportContext &ctx, int guard = 0) {
    if (is_null(node) || guard > 120) return;
    const char *t = ts_node_type(node);
    const int lang = ctx.lang;

    if (lang == LANG_C || lang == LANG_CPP) {
        if (std::strcmp(t, "preproc_include") == 0) {
            TSNode path = field(node, "path");
            if (is_null(path)) {
                uint32_t count = ts_node_named_child_count(node);
                if (count > 0) path = ts_node_named_child(node, 0);
            }
            if (!is_null(path)) add_import_value(ctx, raw_text_from(path, ctx.src));
            return;
        }
    } else if (lang == LANG_PYTHON) {
        if (std::strcmp(t, "import_statement") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                const char *ct = ts_node_type(child);
                if (std::strcmp(ct, "aliased_import") == 0) {
                    uint32_t inner = ts_node_named_child_count(child);
                    if (inner > 0) add_import_value(ctx,
                            raw_text_from(ts_node_named_child(child, 0), ctx.src));
                } else if (std::strcmp(ct, "dotted_name") == 0) {
                    add_import_value(ctx, raw_text_from(child, ctx.src));
                }
            }
            return;
        }
        if (std::strcmp(t, "import_from_statement") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            for (uint32_t i = 0; i < count; i++) {
                TSNode child = ts_node_named_child(node, i);
                const char *ct = ts_node_type(child);
                if (std::strcmp(ct, "relative_import") == 0
                        || std::strcmp(ct, "dotted_name") == 0) {
                    std::string raw = raw_text_from(child, ctx.src);
                    if (raw != ".") add_import_value(ctx, raw);
                    break;
                }
            }
            return;
        }
    } else if (lang == LANG_JAVASCRIPT || lang == LANG_TYPESCRIPT || lang == LANG_TSX) {
        if (std::strcmp(t, "import_statement") == 0
                || std::strcmp(t, "export_statement") == 0) {
            TSNode source = field(node, "source");
            if (is_null(source)) {
                uint32_t count = ts_node_named_child_count(node);
                for (uint32_t i = 0; i < count; i++) {
                    TSNode child = ts_node_named_child(node, i);
                    if (is_type(child, "string")) {
                        source = child;
                        break;
                    }
                }
            }
            if (!is_null(source)) add_import_value(ctx, raw_text_from(source, ctx.src));
            return;
        }
        if (std::strcmp(t, "call_expression") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            if (count >= 2) {
                TSNode fn = ts_node_named_child(node, 0);
                std::string fnText = clean_name(raw_text_from(fn, ctx.src));
                bool isRequire = std::strcmp(ts_node_type(fn), "import") == 0
                        || fnText == "require";
                if (isRequire) {
                    std::string value = first_import_string(
                            ts_node_named_child(node, 1), ctx);
                    add_import_value(ctx, value);
                    return;
                }
            }
        }
    } else if (lang == LANG_PHP) {
        if (std::strcmp(t, "include_expression") == 0
                || std::strcmp(t, "include_once_expression") == 0
                || std::strcmp(t, "require_expression") == 0
                || std::strcmp(t, "require_once_expression") == 0) {
            std::vector<std::string> strings;
            collect_import_strings(node, ctx, strings);
            for (const std::string &value : strings) add_import_value(ctx, value);
            return;
        }
    } else if (lang == LANG_RUBY) {
        if (std::strcmp(t, "call") == 0) {
            uint32_t count = ts_node_named_child_count(node);
            if (count >= 2) {
                std::string method = clean_name(raw_text_from(ts_node_named_child(node, 0), ctx.src));
                if (method == "require_relative" || method == "require") {
                    std::string value = first_import_string(
                            ts_node_named_child(node, 1), ctx);
                    std::string trimmed = trim_import(value);
                    if (method == "require_relative" || trimmed.rfind(".", 0) == 0
                            || trimmed.rfind("/", 0) == 0) {
                        add_import_value(ctx, value);
                    }
                    return;
                }
            }
        }
    } else if (lang == LANG_RUST) {
        if (std::strcmp(t, "mod_item") == 0) {
            TSNode body = field(node, "body");
            if (is_null(body)) {
                std::string name = clean_name(raw_text_from(field(node, "name"), ctx.src));
                add_import_value(ctx, name);
            }
            return;
        }
    }

    uint32_t count = ts_node_named_child_count(node);
    for (uint32_t i = 0; i < count; i++) {
        visit_imports(ts_node_named_child(node, i), ctx, guard + 1);
    }
}

static std::string parse_imports(const char *source, size_t length, int languageId) {
    const TSLanguage *language = language_for(languageId);
    if (language == nullptr) return "[]";
    TSParser *parser = ts_parser_new();
    if (parser == nullptr) return "[]";
    if (!ts_parser_set_language(parser, language)) {
        ts_parser_delete(parser);
        return "[]";
    }
    TSTree *tree = ts_parser_parse_string(parser, nullptr, source,
                                          static_cast<uint32_t>(length));
    if (tree == nullptr) {
        ts_parser_delete(parser);
        return "[]";
    }
    ImportContext ctx;
    ctx.src = source;
    ctx.lang = languageId;
    visit_imports(ts_tree_root_node(tree), ctx);
    std::string out = "[";
    for (size_t i = 0; i < ctx.imports.size(); i++) {
        if (i > 0) out.push_back(',');
        append_json_string(out, ctx.imports[i]);
    }
    out.push_back(']');
    ts_tree_delete(tree);
    ts_parser_delete(parser);
    return out;
}

} // namespace

extern "C" JNIEXPORT jstring JNICALL
Java_com_markoutte_textviewer_TreeSitterBridge_nativeOutline(
        JNIEnv *env, jclass, jstring source, jint languageId) {
    if (env == nullptr || source == nullptr || languageId < 0) {
        return env == nullptr ? nullptr : env->NewStringUTF("[]");
    }
    const char *utf = env->GetStringUTFChars(source, nullptr);
    if (utf == nullptr) return env->NewStringUTF("[]");
    jsize utfLength = env->GetStringUTFLength(source);
    std::string result = parse_outline(utf, static_cast<size_t>(utfLength),
                                       static_cast<int>(languageId));
    env->ReleaseStringUTFChars(source, utf);
    return env->NewStringUTF(result.c_str());
}

extern "C" JNIEXPORT jstring JNICALL
Java_com_markoutte_textviewer_TreeSitterBridge_nativeImports(
        JNIEnv *env, jclass, jstring source, jint languageId) {
    if (env == nullptr || source == nullptr || languageId < 0) {
        return env == nullptr ? nullptr : env->NewStringUTF("[]");
    }
    const char *utf = env->GetStringUTFChars(source, nullptr);
    if (utf == nullptr) return env->NewStringUTF("[]");
    jsize utfLength = env->GetStringUTFLength(source);
    std::string result = parse_imports(utf, static_cast<size_t>(utfLength),
                                       static_cast<int>(languageId));
    env->ReleaseStringUTFChars(source, utf);
    return env->NewStringUTF(result.c_str());
}

#ifdef TS_OUTLINE_CLI
#include <cstdio>
#include <fstream>
#include <sstream>
int main(int argc, char **argv) {
    if (argc < 3) {
        std::fprintf(stderr, "usage: %s <language-id> <file>\n", argv[0]);
        return 2;
    }
    std::ifstream input(argv[2], std::ios::binary);
    std::ostringstream buffer;
    buffer << input.rdbuf();
    std::string source = buffer.str();
    std::string result = parse_outline(source.c_str(), source.size(),
                                       std::atoi(argv[1]));
    std::printf("%s\n", result.c_str());
    std::string imports = parse_imports(source.c_str(), source.size(), std::atoi(argv[1]));
    std::printf("IMPORTS:%s\n", imports.c_str());
    return 0;
}
#endif
