package io.github.juanluci.starling;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.SystemClock;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.List;
import java.util.function.IntConsumer;

/** One window for lookup, explicit selection, risk acknowledgement and cancellation. */
final class ModVersionDialog extends Dialog {
  private static final int BG = 0xff191824, CARD = 0xff242331, BORDER = 0xff39374b;
  private static final int TEXT = 0xfff6f4ff, SOFT = 0xffbdb9d2, PURPLE = 0xffa28aff;
  private static final int INK = 0xff1c1537, LILAC = 0xffc3b4ff, WARN = 0xffffcd87;
  private static final int MATCH = -1, WRAP = -2;
  private final float density;
  private final IntConsumer result;
  private final LinearLayout list;
  private final ScrollView scroll;
  private final TextView title, subtitle, action, cancel;
  private final boolean compact;
  private ModPolicy.Choice selected;
  private LinearLayout selectedRow;
  private boolean warning;
  private long confirmAfter;
  private boolean ended;

  ModVersionDialog(Activity owner, String project, IntConsumer result) {
    super(owner, android.R.style.Theme_Material_Dialog_NoActionBar);
    this.result = result;
    DisplayMetrics dm = owner.getResources().getDisplayMetrics();
    density = dm.density;
    View screen = owner.getWindow().getDecorView();
    int w = screen.getWidth() > 0 ? screen.getWidth() : dm.widthPixels;
    int h = screen.getHeight() > 0 ? screen.getHeight() : dm.heightPixels;
    compact = h < dp(380) || w < dp(400);
    int gap = compact ? 12 : 20;
    int maxHeight = Math.max(dp(160), h - dp(compact ? 24 : 48));
    Window window = getWindow();
    window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
    window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
    window.setDimAmount(0.64f);
    window.setGravity(Gravity.CENTER);
    setCanceledOnTouchOutside(true);
    setOnCancelListener(d -> end(-1));
    setOnDismissListener(d -> end(-1));

    LinearLayout panel = new LinearLayout(getContext()) {
      @Override protected void onMeasure(int width, int height) {
        int available = MeasureSpec.getMode(height) == MeasureSpec.UNSPECIFIED
            ? maxHeight : Math.min(maxHeight, MeasureSpec.getSize(height));
        super.onMeasure(width, MeasureSpec.makeMeasureSpec(available, MeasureSpec.AT_MOST));
      }
    };
    panel.setOrientation(LinearLayout.VERTICAL);
    panel.setBackground(shape(BG, BORDER, 22));
    panel.setPadding(dp(gap), dp(gap), dp(gap), dp(gap));

    LinearLayout head = line();
    View icon = new DownloadIcon();
    icon.setBackground(shape(0xff352d56, 0, 14));
    head.addView(icon, dp(42), dp(42));
    LinearLayout names = column();
    names.setPadding(dp(12), 0, 0, 0);
    title = text("选择下载版本", compact ? 17 : 19, TEXT, true);
    subtitle = text(project, 13, SOFT, false);
    subtitle.setSingleLine();
    subtitle.setEllipsize(TextUtils.TruncateAt.END);
    subtitle.setPadding(0, dp(2), 0, 0);
    names.addView(title);
    names.addView(subtitle);
    head.addView(names, new LinearLayout.LayoutParams(0, WRAP, 1));
    panel.addView(head, MATCH, WRAP);

    scroll = new ScrollView(getContext());
    scroll.setOverScrollMode(View.OVER_SCROLL_IF_CONTENT_SCROLLS);
    scroll.setVerticalScrollBarEnabled(true);
    list = column();
    scroll.addView(list, MATCH, WRAP);
    LinearLayout.LayoutParams body = new LinearLayout.LayoutParams(MATCH, WRAP, 1);
    body.setMargins(0, dp(gap), 0, dp(gap));
    panel.addView(scroll, body);

    LinearLayout buttons = line();
    cancel = button("取消", CARD, TEXT);
    action = button("确认下载", PURPLE, INK);
    cancel.setOnClickListener(v -> {
      if (warning) {
        warning = false;
        list.removeViewAt(list.getChildCount() - 1);
        for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).setVisibility(View.VISIBLE);
        title.setText("选择下载版本");
        cancel.setText("取消");
        action.setText("继续");
        scroll.post(() -> scroll.scrollTo(0, selectedRow.getTop()));
      } else {
        end(-1);
      }
    });
    action.setOnClickListener(v -> accept());
    buttons.addView(cancel, new LinearLayout.LayoutParams(0, WRAP, 1));
    LinearLayout.LayoutParams main = new LinearLayout.LayoutParams(0, WRAP, 1.65f);
    main.leftMargin = dp(10);
    buttons.addView(action, main);
    panel.addView(buttons, MATCH, WRAP);
    setContentView(panel);
    window.setLayout(Math.min(dp(510), w - dp(28)), WRAP);
  }

  void loading() {
    action.setVisibility(View.GONE);
    LinearLayout wait = line();
    wait.setGravity(Gravity.CENTER);
    wait.setMinimumHeight(dp(78));
    ProgressBar spinner = new ProgressBar(getContext());
    spinner.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PURPLE));
    wait.addView(spinner, dp(22), dp(22));
    wait.addView(text("   正在查询兼容版本…", 14, SOFT, false));
    list.addView(wait);
  }

  void unavailable(String message) {
    list.removeAllViews();
    title.setText("暂时无法下载");
    cancel.setText("关闭");
    action.setVisibility(View.GONE);
    list.addView(text(message, 15, SOFT, false));
  }

  void choices(String project, List<ModPolicy.Choice> versions) {
    list.removeAllViews();
    subtitle.setText(project + "  ·  " + versions.size() + " 个版本");
    action.setVisibility(View.VISIBLE);
    action.setEnabled(false);
    action.setAlpha(0.46f);
    for (int i = 0; i < versions.size(); i++) {
      ModPolicy.Choice item = versions.get(i);
      LinearLayout row = line();
      int pad = dp(compact ? 8 : 11);
      row.setPadding(dp(13), pad, dp(13), pad);
      row.setMinimumHeight(dp(54));
      LinearLayout labels = column();
      LinearLayout top = line();
      TextView version = text(item.version, 16, TEXT, true);
      version.setMaxWidth(Math.min(dp(305), getContext().getResources().getDisplayMetrics().widthPixels / 2));
      top.addView(version, new LinearLayout.LayoutParams(WRAP, WRAP, 0));
      if (i == 0 && item.status >= ModPolicy.PREVIOUS) {
        String badge = item.status == ModPolicy.CONTENT ? "最新" :
            item.status == ModPolicy.PREVIOUS ? "曾通过" : "推荐";
        TextView tag = text(badge, 11, LILAC, true);
        tag.setPadding(dp(7), dp(2), dp(7), dp(2));
        tag.setBackground(shape(0xff403462, 0, 8));
        LinearLayout.LayoutParams chip = new LinearLayout.LayoutParams(WRAP, WRAP);
        chip.leftMargin = dp(9);
        top.addView(tag, chip);
      }
      labels.addView(top);
      TextView state = text(item.label(), 12, item.status == ModPolicy.FAILED ? WARN : SOFT, false);
      state.setPadding(0, dp(2), 0, 0);
      labels.addView(state);
      row.addView(labels, new LinearLayout.LayoutParams(0, WRAP, 1));
      row.addView(new View(getContext()), dp(20), dp(20));
      decorate(row, false);
      row.setFocusable(true);
      row.setContentDescription(item.version + "，" + item.label());
      row.setOnClickListener(v -> {
        if (selectedRow != null) decorate(selectedRow, false);
        selectedRow = row;
        selected = item;
        decorate(row, true);
        action.setEnabled(true);
        action.setAlpha(1f);
        action.setText(needsWarning() ? "继续" : "确认下载");
      });
      LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(MATCH, WRAP);
      if (i != 0) slot.topMargin = dp(7);
      list.addView(row, slot);
    }
    scroll.scrollTo(0, 0);
  }

  private boolean needsWarning() {
    return selected.status < ModPolicy.LIVE;
  }

  private void accept() {
    if (selected == null || ended || SystemClock.uptimeMillis() < confirmAfter) return;
    if (warning || !needsWarning()) {
      end(selected.index);
      return;
    }
    warning = true;
    // A double tap on Continue must not accept a warning the player has not seen.
    confirmAfter = SystemClock.uptimeMillis() + 500;
    for (int i = 0; i < list.getChildCount(); i++) list.getChildAt(i).setVisibility(View.GONE);
    title.setText("确认兼容性风险");
    String why = selected.status == ModPolicy.FAILED
        ? "这个版本在 Starling 0.9.4 上有编译失败记录，建议改选其他版本。"
        : selected.status == ModPolicy.PREVIOUS
        ? "这个版本曾编译成功，目前还无法确认是否可用。"
        : "暂时无法确认这个版本能否在 Starling 0.9.4 上使用。";
    LinearLayout info = column();
    info.setBackground(shape(CARD, BORDER, 14));
    info.setPadding(dp(14), dp(12), dp(14), dp(12));
    info.addView(text(selected.version + "  ·  " + selected.label(), 15, WARN, true));
    TextView hint = text(why + "下载后可能需要重新编译，也可能编译失败。更新前请备份存档。", 14, TEXT, false);
    hint.setLineSpacing(dp(3), 1);
    hint.setPadding(0, dp(7), 0, 0);
    info.addView(hint);
    list.addView(info);
    scroll.scrollTo(0, 0);
    cancel.setText("重新选择");
    action.setText("仍要下载");
  }

  private void end(int value) {
    if (ended) return;
    ended = true;
    result.accept(value);
    if (isShowing()) dismiss();
  }

  private void decorate(LinearLayout row, boolean active) {
    row.setSelected(active);
    row.setBackground(ripple(shape(active ? 0xff332b50 : CARD, active ? PURPLE : BORDER, 14)));
    View dot = row.getChildAt(1);
    dot.setBackground(shape(active ? PURPLE : Color.TRANSPARENT, active ? LILAC : 0xff77748c, 12));
    dot.setForeground(active ? new android.graphics.drawable.InsetDrawable(
        shape(INK, 0, 5), dp(6)) : null);
  }

  private TextView button(String label, int color, int ink) {
    TextView view = text(label, 15, ink, true);
    view.setGravity(Gravity.CENTER);
    view.setMinimumHeight(dp(46));
    view.setFocusable(true);
    view.setPadding(dp(6), dp(8), dp(6), dp(8));
    view.setBackground(ripple(shape(color, 0, 16)));
    return view;
  }

  private RippleDrawable ripple(GradientDrawable bg) {
    return new RippleDrawable(android.content.res.ColorStateList.valueOf(0x28ffffff), bg, null);
  }

  private GradientDrawable shape(int color, int border, int radius) {
    GradientDrawable bg = new GradientDrawable();
    bg.setCornerRadius(dp(radius));
    bg.setColor(color);
    if (border != 0) bg.setStroke(dp(1), border);
    return bg;
  }

  private int dp(int n) { return Math.round(n * density); }

  private LinearLayout line() {
    LinearLayout row = new LinearLayout(getContext());
    row.setGravity(Gravity.CENTER_VERTICAL);
    return row;
  }

  private LinearLayout column() {
    LinearLayout col = new LinearLayout(getContext());
    col.setOrientation(LinearLayout.VERTICAL);
    return col;
  }

  private TextView text(String label, int size, int color, boolean bold) {
    TextView view = new TextView(getContext());
    view.setText(label);
    view.setTextColor(color);
    view.setTextSize(size);
    view.setIncludeFontPadding(false);
    if (bold) view.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
    return view;
  }

  private final class DownloadIcon extends View {
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    DownloadIcon() {
      super(ModVersionDialog.this.getContext());
      stroke.setColor(LILAC);
      stroke.setStrokeWidth(2.1f);
      stroke.setStrokeCap(Paint.Cap.ROUND);
    }
    @Override protected void onDraw(Canvas canvas) {
      canvas.scale(getWidth() / 42f, getHeight() / 42f);
      canvas.drawLine(21, 11, 21, 24, stroke);
      canvas.drawLine(15, 18, 21, 24, stroke);
      canvas.drawLine(27, 18, 21, 24, stroke);
      canvas.drawLine(12, 27, 12, 30, stroke);
      canvas.drawLine(12, 30, 30, 30, stroke);
      canvas.drawLine(30, 30, 30, 27, stroke);
    }
  }
}
