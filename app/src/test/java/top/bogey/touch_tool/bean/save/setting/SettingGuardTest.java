package top.bogey.touch_tool.bean.save.setting;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import top.bogey.touch_tool.bean.action.ActionMap;

// 设置项守卫：键名必须走 SettingKeys、两套设置布局必须同步、分组枚举必须与数组逐位对应
public class SettingGuardTest {
    private static final Pattern KEY_CONSTANT = Pattern.compile("String (\\w+) = \"([^\"]+)\"");
    private static final Pattern KEY_REFERENCE = Pattern.compile("SettingKeys\\.(\\w+)");
    private static final Pattern RAW_KEY = Pattern.compile("new \\w+(?:<>)?\\(\\s*\"[A-Z0-9_]+\"");
    private static final Pattern ID_ATTRIBUTE = Pattern.compile("android:id=\"@\\+id/(\\w+)\"");
    private static final Pattern ARRAY_ITEMS = Pattern.compile("<item>([^<]*)</item>");

    private static Path moduleFile(String relative) {
        Path path = Paths.get(relative);
        if (Files.exists(path)) return path;
        return Paths.get("app", relative);
    }

    private static String read(String relative) throws IOException {
        return new String(Files.readAllBytes(moduleFile(relative)), StandardCharsets.UTF_8);
    }

    // SettingSaver 里不能再出现裸键字符串，且引用到的键都必须在 SettingKeys 声明
    @Test
    public void settingSaverUsesRegisteredKeys() throws IOException {
        String keys = read("src/main/java/top/bogey/touch_tool/bean/save/setting/SettingKeys.java");
        String saver = read("src/main/java/top/bogey/touch_tool/bean/save/setting/SettingSaver.java");

        Set<String> declaredNames = new LinkedHashSet<>();
        Set<String> declaredValues = new LinkedHashSet<>();
        Matcher constantMatcher = KEY_CONSTANT.matcher(keys);
        while (constantMatcher.find()) {
            declaredNames.add(constantMatcher.group(1));
            assertTrue("键值重复：" + constantMatcher.group(2), declaredValues.add(constantMatcher.group(2)));
        }
        assertTrue("SettingKeys 没有声明任何键", declaredNames.size() > 0);

        Set<String> usedNames = new TreeSet<>();
        Matcher referenceMatcher = KEY_REFERENCE.matcher(saver);
        while (referenceMatcher.find()) usedNames.add(referenceMatcher.group(1));
        assertTrue("SettingSaver 没有引用 SettingKeys", usedNames.size() > 0);

        Set<String> unknown = new TreeSet<>(usedNames);
        unknown.removeAll(declaredNames);
        assertTrue("SettingSaver 引用了未登记的键：" + unknown, unknown.isEmpty());

        Matcher rawMatcher = RAW_KEY.matcher(saver);
        assertTrue("SettingSaver 里还有裸键字面量，请改用 SettingKeys 常量", !rawMatcher.find());
    }

    // 设置页两套布局的行 id 必须完全一致：只往一套里加行会在另一套上空指针崩溃
    @Test
    public void settingLayoutsStayInSync() throws IOException {
        Set<String> portrait = ids(read("src/main/res/layout/view_setting.xml"));
        Set<String> landscape = ids(read("src/main/res/layout-land/view_setting.xml"));

        assertTrue("竖屏设置页没有可用的行 id", portrait.size() > 0);

        Set<String> onlyPortrait = new TreeSet<>(portrait);
        onlyPortrait.removeAll(landscape);
        Set<String> onlyLandscape = new TreeSet<>(landscape);
        onlyLandscape.removeAll(portrait);

        assertTrue("只存在于竖屏布局：" + onlyPortrait, onlyPortrait.isEmpty());
        assertTrue("只存在于横屏布局：" + onlyLandscape, onlyLandscape.isEmpty());
    }

    // 分组枚举与数组逐位对应，改名/增删必须两边同步
    @Test
    public void actionGroupsMatchArray() throws IOException {
        String arrays = read("src/main/res/values/string_array.xml");
        int count = countArrayItems(arrays, "action_group");
        assertEquals("ActionMap.ActionGroupType 数量与 R.array.action_group 不一致",
                ActionMap.ActionGroupType.values().length, count);
    }

    private static Set<String> ids(String layout) {
        Set<String> ids = new TreeSet<>();
        Matcher matcher = ID_ATTRIBUTE.matcher(layout);
        while (matcher.find()) ids.add(matcher.group(1));
        return ids;
    }

    private static int countArrayItems(String xml, String name) {
        int start = xml.indexOf("<string-array name=\"" + name + "\">");
        if (start < 0) return -1;
        int end = xml.indexOf("</string-array>", start);
        if (end < 0) return -1;
        String body = xml.substring(start, end);
        int count = 0;
        Matcher matcher = ARRAY_ITEMS.matcher(body);
        while (matcher.find()) count++;
        return count;
    }
}
