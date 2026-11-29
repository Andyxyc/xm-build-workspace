package com.xiaomo.callaid;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import java.lang.reflect.Method;
import de.robv.android.xposed.XposedHelpers;

/** 只读获取电话对象与本机通讯录中的显示名，不记录来电号码。 */
final class CallDetails {
    private CallDetails() {}

    static String incomingNumber(Object presenter) {
        try {
            Object list = field(presenter, "mCallList");
            if (list == null) {
                Class<?> cl = XposedHelpers.findClass("com.android.incallui.CallList",
                        presenter.getClass().getClassLoader());
                list = invokeStatic(cl, "getInstance");
            }
            if (list == null) return null;
            Object call = invoke(list, "getIncomingCall");
            if (call == null) return null;
            for (String method : new String[]{"getNumber", "getPhoneNumber", "getHandle"}) {
                String number = parseNumber(invoke(call, method));
                if (number != null) return number;
            }
            Object telecomCall = invoke(call, "getTelecomCall");
            if (telecomCall == null) telecomCall = field(call, "mTelecomCall");
            Object details = invoke(telecomCall, "getDetails");
            return parseNumber(invoke(details, "getHandle"));
        } catch (Throwable ignored) {
            return null;
        }
    }

    static String contactName(Context context, String number) {
        if (number == null || number.isEmpty() || context == null) return "";
        Cursor cursor = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            cursor = context.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME},
                    null, null, null);
            if (cursor != null && cursor.moveToFirst())
                return Phrase.sanitize(cursor.getString(0));
        } catch (Throwable ignored) {
            // 无通讯录访问权限时安全退化成普通提示
        } finally {
            if (cursor != null) cursor.close();
        }
        return "";
    }

    private static String parseNumber(Object obj) {
        if (obj == null) return null;
        String raw = obj instanceof Uri
                ? ((Uri) obj).getSchemeSpecificPart() : obj.toString();
        if (raw == null || raw.isEmpty()) return null;
        if (raw.startsWith("tel:")) raw = raw.substring(4);
        if (!raw.matches("[+0-9*#() .-]{3,64}")) return null;
        return raw;
    }

    private static Object field(Object target, String name) {
        if (target == null) return null;
        try { return XposedHelpers.getObjectField(target, name); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invoke(Object target, String method) {
        if (target == null) return null;
        try { return XposedHelpers.callMethod(target, method); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invokeStatic(Class<?> cls, String method) {
        try {
            Method m = cls.getDeclaredMethod(method);
            m.setAccessible(true);
            return m.invoke(null);
        } catch (Throwable ignored) { return null; }
    }
}
