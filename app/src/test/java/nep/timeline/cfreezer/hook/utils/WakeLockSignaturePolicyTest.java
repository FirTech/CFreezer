package nep.timeline.cfreezer.hook.utils;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.fail;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

public class WakeLockSignaturePolicyTest {
    private static final List<String> BASE_NINE = List.of(
            "android.os.IBinder", "int", "int", "java.lang.String", "java.lang.String",
            "android.os.WorkSource", "java.lang.String", "int", "int");

    /** 三星 Android 14+ 在基础九参之后又多了一个 boolean，共 11 个。 */
    @Test
    public void samsungOnAndroid14NeedsTheElevenParameterSignature() {
        List<String> expected = new ArrayList<>(BASE_NINE);
        expected.add("android.os.IWakeLockCallback");
        expected.add("boolean");

        assertEquals(expected, names(WakeLockSignaturePolicy.parameterTypes(true, 34)));
    }

    /** 三星分支是「三星 且 SDK>=34」，缺任意一半都不该走 11 参。 */
    @Test
    public void samsungOnAndroid13KeepsTheTenParameterSignature() {
        assertEquals(10, WakeLockSignaturePolicy.parameterTypes(true, 33).length);
    }

    @Test
    public void nonSamsungOnAndroid14KeepsTheTenParameterSignature() {
        assertEquals(10, WakeLockSignaturePolicy.parameterTypes(false, 34).length);
    }

    /** SDK>32 的差异是末尾多一个 IWakeLockCallback，与厂商无关。 */
    @Test
    public void android13NeedsTheTrailingCallbackParameter() {
        List<String> expected = new ArrayList<>(BASE_NINE);
        expected.add("android.os.IWakeLockCallback");

        assertEquals(expected, names(WakeLockSignaturePolicy.parameterTypes(false, 33)));
    }

    @Test
    public void android12AndOlderKeepTheNineParameterSignature() {
        assertEquals(BASE_NINE, names(WakeLockSignaturePolicy.parameterTypes(false, 32)));
        assertEquals(BASE_NINE, names(WakeLockSignaturePolicy.parameterTypes(false, 28)));
    }

    private static List<String> names(Object[] parameterTypes) {
        List<String> names = new ArrayList<>();
        for (Object type : parameterTypes) {
            if (type instanceof Class)
                names.add(((Class<?>) type).getName());
            else if (type instanceof String)
                // IWakeLockCallback 以类名形式传入，由 XposedHelpers 用正确的类加载器解析
                names.add((String) type);
            else
                fail("unexpected parameter type: " + type);
        }
        return names;
    }
}
