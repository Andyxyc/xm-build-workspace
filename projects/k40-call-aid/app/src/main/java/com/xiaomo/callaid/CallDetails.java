package com.xiaomo.callaid;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.telecom.Call;
import java.lang.reflect.Method;
import de.robv.android.xposed.XposedHelpers;

/** 在 InCallUI 进程内读取既有来电对象；姓名和号码只用于播报，不会写入日志。 */
final class CallDetails {
    private CallDetails() {}

    static Object incomingCall(Object presenter) {
        if (presenter == null) return null;
        try {
            Object list = field(presenter, "mCallList");
            if (list == null) {
                Class<?> cls = XposedHelpers.findClass("com.android.incallui.CallList",
                        presenter.getClass().getClassLoader());
                list = invokeStatic(cls, "getInstance");
            }
            if (list == null) return null;
            Object incoming = invoke(list, "getIncomingCall");
            if (incoming == null) incoming = invoke(list, "getFirstCallWithState", 4);
            return incoming;
        } catch (Throwable ignored) { return null; }
    }

    static Call telecomCall(Object incoming) {
        if (incoming instanceof Call) return (Call) incoming;
        for (String key : new String[]{"getTelecomCall", "getCall"}) {
            Object value = invoke(incoming, key);
            if (value instanceof Call) return (Call) value;
        }
        for (String key : new String[]{"mTelecomCall", "telecomCall"}) {
            Object value = field(incoming, key);
            if (value instanceof Call) return (Call) value;
        }
        return null;
    }

    static boolean answerViaTelecomAdapter(Object incoming, Object presenter) {
        try {
            Object id = invoke(incoming, "getId");
            if (!(id instanceof String)) return false;
            ClassLoader cl = presenter.getClass().getClassLoader();
            Class<?> adapterClass = XposedHelpers.findClass("com.android.incallui.TelecomAdapter", cl);
            Object adapter = invokeStatic(adapterClass, "getInstance");
            if (adapter == null) return false;
            XposedHelpers.callMethod(adapter, "answerCall", (String) id, 0);
            return true;
        } catch (Throwable ignored) { return false; }
    }

    static String incomingNumber(Object presenter) {
        Object incoming = incomingCall(presenter);
        if (incoming == null) return null;
        Call telecom = telecomCall(incoming);
        if (telecom != null && telecom.getDetails() != null) {
            String fromHandle = parseNumber(telecom.getDetails().getHandle());
            if (fromHandle != null) return fromHandle;
        }
        for (String method : new String[]{"getNumber", "getPhoneNumber", "getHandle"}) {
            String value = parseNumber(invoke(incoming, method));
            if (value != null) return value;
        }
        Object details = invoke(incoming, "getDetails");
        return parseNumber(invoke(details, "getHandle"));
    }

    static String existingDisplayName(Object presenter) {
        Object incoming = incomingCall(presenter);
        if (incoming == null) return "";
        for (String method : new String[]{"getContactName", "getName", "getDisplayName",
                "getCallerDisplayName", "getCnapName"}) {
            String value = safeName(invoke(incoming, method));
            if (!value.isEmpty()) return value;
        }
        Call telecom = telecomCall(incoming);
        if (telecom != null && telecom.getDetails() != null) {
            return safeName(telecom.getDetails().getCallerDisplayName());
        }
        return "";
    }

    static String contactName(Context context, String number) {
        if (number == null || number.isEmpty() || context == null) return "";
        Cursor cursor = null;
        try {
            Uri uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(number));
            cursor = context.getContentResolver().query(uri,
                    new String[]{ContactsContract.PhoneLookup.DISPLAY_NAME}, null, null, null);
            if (cursor != null && cursor.moveToFirst())
                return safeName(cursor.getString(0));
        } catch (SecurityException denied) {
            Logger.note("InCallUI 未获得联系人读取权限");
        } catch (Throwable e) {
            Logger.note("联系人匹配失败: " + e.getClass().getSimpleName());
        } finally {
            if (cursor != null) cursor.close();
        }
        return "";
    }

    private static String safeName(Object obj) {
        if (!(obj instanceof String)) return "";
        String name = Phrase.sanitize((String) obj);
        if (name.isEmpty() || name.matches("[+0-9*#() .-]{3,64}") ||
                name.equals("未知") || name.equals("未知号码") ||
                name.equalsIgnoreCase("unknown")) return "";
        return name;
    }

    private static String parseNumber(Object obj) {
        if (obj == null) return null;
        String raw = obj instanceof Uri
                ? ((Uri) obj).getSchemeSpecificPart() : obj.toString();
        if (raw == null || raw.isEmpty()) return null;
        if (raw.startsWith("tel:")) raw = raw.substring(4);
        return raw.matches("[+0-9*#() .-]{3,64}") ? raw : null;
    }

    private static Object field(Object obj, String name) {
        if (obj == null) return null;
        try { return XposedHelpers.getObjectField(obj, name); }
        catch (Throwable ignored) { return null; }
    }

    private static Object invoke(Object obj, String method, Object... args) {
        if (obj == null) return null;
        try { return XposedHelpers.callMethod(obj, method, args); }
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
