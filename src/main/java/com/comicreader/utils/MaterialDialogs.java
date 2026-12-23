package com.comicreader.utils;

import androidx.appcompat.app.AppCompatActivity;

import com.comicreader.R;
import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.google.android.material.bottomsheet.BottomSheetDialog;

/**
 * 统一的 Material 弹框工厂：根据当前昼夜模式返回对应的主题与构造器。
 * 所有现代化弹框都通过此类创建，保证圆角、表面色、强调色、文字色一致且跟随昼夜。
 */
public final class MaterialDialogs {

    private MaterialDialogs() {
    }

    /** 居中 MaterialAlertDialog 主题：跟随当前昼夜模式（深色用 MaterialDialog，日间用 MaterialDialog.Light） */
    public static int getDialogTheme(boolean dark) {
        return dark ? R.style.ThemeOverlay_App_MaterialDialog
                : R.style.ThemeOverlay_App_MaterialDialog_Light;
    }

    /** 底部抽屉主题：暗色 false / 日间 true 由 dark 决定 */
    public static int getBottomSheetTheme(boolean dark) {
        return dark ? R.style.ThemeOverlay_App_BottomSheet
                : R.style.ThemeOverlay_App_BottomSheet_Light;
    }

    /** 创建一个已应用正确主题的 MaterialAlertDialogBuilder */
    public static MaterialAlertDialogBuilder builder(AppCompatActivity activity, boolean dark) {
        return new MaterialAlertDialogBuilder(activity, getDialogTheme(dark));
    }

    /** 创建一个已应用正确主题的 BottomSheetDialog */
    public static BottomSheetDialog bottomSheet(AppCompatActivity activity, boolean dark) {
        return new BottomSheetDialog(activity, getBottomSheetTheme(dark));
    }
}
