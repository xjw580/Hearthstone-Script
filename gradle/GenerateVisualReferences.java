import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.nio.file.*;
import java.util.*;
import java.io.IOException;

/**
 * 从视觉定义生成 Kotlin 强类型引用
 * @author 肖嘉威
 * @date 2026/11/11 22:25
 */
class GenerateVisualReferences {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String RUNTIME_PACKAGE = "club.xiaojiawei.hs.runtime.visual";
    private static final String WINDOWS_PACKAGE = "club.xiaojiawei.hs.app.plugin";
    private static final List<String> TEMPLATE_GROUPS = List.of(
            "result-templates/json/pages", "result-templates/json/matching", "result-templates/json/actions",
            "result-templates/json/emotes", "object-frames/json", "result-templates/json/status");
    private static final Set<String> TEMPLATE_KINDS = Set.of("RESULT", "OBJECT");
    private static final String IDENTIFIER = "[a-z][a-z0-9]*(?:_[a-z0-9]+)*";
    private static final String CONTROL_ID = IDENTIFIER + "\\." + IDENTIFIER + "(?:\\[(?:0|[1-9][0-9]*)\\])*";

    private static String symbol(String id) {
        String value = id.replaceAll("[^A-Za-z0-9_]+", "_").replaceAll("_+$", "").toUpperCase(Locale.ROOT);
        if (value.isEmpty() || Character.isDigit(value.charAt(0))) value = "_" + value;
        return value;
    }

    static String quote(String value) throws IOException {
        return JSON.writeValueAsString(value).replace("$", "\\$");
    }

    static List<Path> files(Path directory) throws IOException {
        if (!Files.exists(directory)) return List.of();
        try (var stream = Files.list(directory)) {
            return stream.filter(p -> p.toString().endsWith(".json") && !p.toString().endsWith(".draft.json")).sorted().toList();
        }
    }

    private static String field(JsonNode node, String name, Path path) throws IOException {
        JsonNode value = node.get(name);
        if (value == null || !value.isTextual() || value.asText().isBlank())
            throw new IOException(path + ": 缺少字段 " + name);
        return value.asText();
    }

    private static final class ArrayNode {
        final Map<Integer, ArrayNode> children = new TreeMap<>();
        String field;

        String expression() throws IOException {
            if (children.isEmpty()) return field;
            List<String> values = new ArrayList<>();
            for (var entry : children.entrySet()) {
                if (entry.getKey() != values.size()) throw new IOException("控件数组索引不连续");
                values.add(entry.getValue().expression());
            }
            return "listOf(" + String.join(", ", values) + ")";
        }
    }

    public static void main(String[] args) throws Exception {
        String target = args[0];
        Path output = Path.of(args[1]);
        Path root = Path.of(args[2]);
        switch (target) {
            case "controls" -> writeControls(output, root);
            case "windows" -> writeTemplates(output, readTemplates(root));
            default -> throw new IOException("未知的视觉引用目标：" + target);
        }
    }

    record Template(String id, String kind, String relativePath) {
    }

    static Map<String, Template> readTemplates(Path root) throws IOException {
        Map<String, Template> templates = new TreeMap<>();
        for (String group : TEMPLATE_GROUPS) {
            for (Path path : files(root.resolve(group))) {
                Template template = readTemplate(root, group + "/" + path.getFileName(), "label");
                if (templates.putIfAbsent(template.id(), template) != null)
                    throw new IOException("模板 ID 重复：" + template.id());
            }
        }
        return templates;
    }

    @FunctionalInterface
    interface TemplatePaths {
        String render(Template template) throws IOException;
    }

    private static void writeTemplates(Path output, Map<String, Template> templates) throws IOException {
        StringBuilder source = header(WINDOWS_PACKAGE);
        TemplatePaths paths = template -> {
            String path = template.relativePath();
            return quote(path.substring(0, path.length() - ".json".length()));
        };
        appendTemplates(source, templates.values(), "RESULT", "Result", paths);
        appendTemplates(source, templates.values(), "OBJECT", "Object", paths);
        write(output, WINDOWS_PACKAGE, "VisualReferences.kt", source);
    }

    static Template readTemplate(Path root, String relative, String fallbackLabel) throws IOException {
        Path path = root.resolve(relative);
        JsonNode node = JSON.readTree(path.toFile());
        String id = field(node, "id", path);
        field(node, node.has("label") ? "label" : fallbackLabel, path);
        if (!id.matches(IDENTIFIER) || !path.getFileName().toString().equals(id + ".json"))
            throw new IOException("模板 ID 或文件名无效：" + path);
        String kind = field(node, "kind", path);
        if (!TEMPLATE_KINDS.contains(kind)) throw new IOException("模板类型无效：" + path);
        return new Template(id, kind, relative);
    }

    static void appendTemplates(StringBuilder source, Collection<Template> templates, String kind,
                                String refPrefix, TemplatePaths paths)
            throws IOException {
        String ref = refPrefix + "TemplateRef";
        Map<String, Template> members = new TreeMap<>();
        for (Template template : templates) {
            if (!kind.equals(template.kind())) continue;
            String key = symbol(template.id());
            if (members.putIfAbsent(key, template) != null)
                throw new IOException("模板代码名称冲突：" + key);
        }
        source.append("object ").append(refPrefix).append("Templates {\n");
        for (var entry : members.entrySet()) {
            Template template = entry.getValue();
            source.append("    val ").append(entry.getKey()).append(" = ").append(ref)
                    .append("(").append(quote(template.id())).append(", ").append(paths.render(template)).append(")\n");
        }
        source.append("    val all: List<").append(ref).append("> = listOf(")
                .append(String.join(", ", members.keySet())).append(")\n}\n\n");
    }

    private static void writeControls(Path output, Path manifest) throws IOException {
        JsonNode nodes = JSON.readTree(manifest.toFile());
        if (!nodes.isArray() || nodes.isEmpty()) throw new IOException("控件 ID 清单为空或格式无效");
        Set<String> ids = new TreeSet<>();
        for (JsonNode node : nodes) {
            String id = node.textValue();
            if (id == null || !id.matches(CONTROL_ID)) throw new IOException("控件 ID 无效：" + node);
            if (!ids.add(id)) throw new IOException("控件 ID 重复：" + id);
        }
        Map<String, Map<String, String>> controls = new TreeMap<>();
        for (String id : ids) {
            String group = id.substring(0, id.indexOf('.'));
            String key = symbol(id.substring(id.indexOf('.') + 1));
            if (controls.computeIfAbsent(group, k -> new TreeMap<>()).putIfAbsent(key, id) != null)
                throw new IOException("控件代码名称冲突：" + group + "." + key);
        }
        StringBuilder source = header(RUNTIME_PACKAGE);
        source.append("import club.xiaojiawei.hs.runtime.PageControlRef\n\n");
        source.append("object PageControls {\n");
        Set<String> groupNames = new HashSet<>();
        for (var group : controls.entrySet()) {
            StringBuilder nameBuilder = new StringBuilder();
            for (String word : group.getKey().split("_"))
                nameBuilder.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
            String groupName = nameBuilder.toString();
            if (!groupNames.add(groupName)) throw new IOException("控件分组代码名称冲突：" + groupName);
            source.append("    object ").append(groupName).append(" {\n");
            for (var item : group.getValue().entrySet())
                source.append("        val ").append(item.getKey())
                        .append(" = PageControlRef(").append(quote(item.getValue())).append(")\n");
            Map<String, ArrayNode> arrays = new TreeMap<>();
            Map<String, Integer> dimensions = new HashMap<>();
            for (var item : group.getValue().entrySet()) {
                String id = item.getValue();
                if (!id.contains("[")) continue;
                String name = symbol(id.substring(id.indexOf('.') + 1, id.indexOf('[')));
                if (group.getValue().containsKey(name)) throw new IOException("控件数组名称冲突：" + name);
                int rank = (int) id.chars().filter(c -> c == '[').count();
                if (dimensions.computeIfAbsent(name, k -> rank) != rank)
                    throw new IOException("同一控件的数组维度须一致：" + id);
                ArrayNode node = arrays.computeIfAbsent(name, k -> new ArrayNode());
                var matcher = java.util.regex.Pattern.compile("\\[(\\d+)\\]").matcher(id);
                while (matcher.find())
                    node = node.children.computeIfAbsent(Integer.parseInt(matcher.group(1)), k -> new ArrayNode());
                node.field = item.getKey();
            }
            for (var array : arrays.entrySet())
                source.append("        val ").append(array.getKey())
                        .append(" = ").append(array.getValue().expression()).append("\n");
            source.append("    }\n");
        }
        source.append("}\n");
        write(output, RUNTIME_PACKAGE, "PageControls.kt", source);
    }

    static StringBuilder header(String packageName) {
        return new StringBuilder("package ").append(packageName).append("\n\n");
    }

    static void write(Path output, String packageName, String file, StringBuilder source) throws IOException {
        Path target = output.resolve(packageName.replace('.', '/')).resolve(file);
        Files.createDirectories(target.getParent());
        Files.writeString(target, source.toString());
    }
}
