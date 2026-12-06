package edu.hitsz.aircraftwar.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import edu.hitsz.aircraftwar.R;
import edu.hitsz.aircraftwar.db.ScoreRecord;

/**
 * 排行榜列表适配器（本地 SQLite 榜与云端最高分榜共用）。
 * <p>
 * 使用 {@link BaseAdapter} + 复用 {@code convertView} + {@link ViewHolder}，
 * 前三名提供金/银/铜徽章样式（第一名整行高亮）。
 * 本地模式显示行末删除按钮；云端模式隐藏删除按钮，并对当前玩家自己标出「（我）」。
 */
public class RankAdapter extends BaseAdapter {

    /** 点删除按钮的回调，由 Activity 实现（删库 + 刷新） */
    public interface OnDeleteListener {
        void onDelete(ScoreRecord record);
    }

    private final LayoutInflater inflater;
    private final List<ScoreRecord> data = new ArrayList<>();
    private final OnDeleteListener deleteListener;
    private final SimpleDateFormat timeFmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());

    private boolean cloudMode = false;
    private String currentPlayerName = "";

    public RankAdapter(Context context, OnDeleteListener deleteListener) {
        this.inflater = LayoutInflater.from(context);
        this.deleteListener = deleteListener;
    }

    public void setDisplayMode(boolean cloudMode, String currentPlayerName) {
        this.cloudMode = cloudMode;
        this.currentPlayerName = currentPlayerName == null ? "" : currentPlayerName.trim();
    }

    /** 替换数据源并刷新列表（课件第 4 页：数据随列表刷新） */
    public void submit(List<ScoreRecord> records) {
        data.clear();
        data.addAll(records);
        notifyDataSetChanged();
    }

    @Override
    public int getCount() {
        return data.size();
    }

    @Override
    public ScoreRecord getItem(int position) {
        return data.get(position);
    }

    @Override
    public long getItemId(int position) {
        ScoreRecord item = data.get(position);
        return item.id > 0 ? item.id : position;
    }

    @Override
    public View getView(int position, View convertView, ViewGroup parent) {
        ViewHolder holder;
        if (convertView == null) {
            convertView = inflater.inflate(R.layout.item_rank, parent, false);
            holder = new ViewHolder();
            holder.tvRank = convertView.findViewById(R.id.tv_rank);
            holder.tvName = convertView.findViewById(R.id.tv_name);
            holder.tvTime = convertView.findViewById(R.id.tv_time);
            holder.tvScore = convertView.findViewById(R.id.tv_score);
            holder.btnDelete = convertView.findViewById(R.id.btn_delete);
            convertView.setTag(holder);
        } else {
            holder = (ViewHolder) convertView.getTag();
        }

        Context ctx = parent.getContext();
        ScoreRecord record = data.get(position);
        int rank = position + 1;
        holder.tvRank.setText(String.valueOf(rank));

        boolean isSelfInCloud = cloudMode
                && !currentPlayerName.isEmpty()
                && currentPlayerName.equals(record.name);
        holder.tvName.setText(isSelfInCloud ? record.name + "（我）" : record.name);
        holder.tvName.setTextColor(ctx.getColor(
                isSelfInCloud ? R.color.accent : R.color.text_primary));

        holder.tvScore.setText(String.valueOf(record.score));
        String timeText = record.createdAt > 0
                ? timeFmt.format(new Date(record.createdAt))
                : (cloudMode ? "云端最高分" : "本地战绩");
        holder.tvTime.setText(cloudMode ? "最高纪录 · " + timeText : timeText);

        // 第一名整行高亮（课件第 4 页明确要求），前 3 名附带金/银/铜圆标
        boolean isFirst = position == 0;
        convertView.setBackgroundResource(
                isFirst ? R.drawable.bg_rank_item_first : R.drawable.bg_rank_item);

        if (rank <= 3) {
            int badgeColor = rank == 1 ? ctx.getColor(R.color.medal_gold)
                    : (rank == 2 ? ctx.getColor(R.color.medal_silver)
                    : ctx.getColor(R.color.medal_bronze));
            GradientDrawable badge = new GradientDrawable();
            badge.setShape(GradientDrawable.OVAL);
            badge.setColor((badgeColor & 0x00FFFFFF) | 0x26000000);
            badge.setStroke(Math.round(1.4f * ctx.getResources().getDisplayMetrics().density), badgeColor);
            holder.tvRank.setBackground(badge);
            holder.tvRank.setTextColor(badgeColor);
            holder.tvScore.setTextColor(rank == 1
                    ? ctx.getColor(R.color.medal_gold) : ctx.getColor(R.color.text_primary));
        } else {
            holder.tvRank.setBackground(null);
            holder.tvRank.setTextColor(ctx.getColor(R.color.text_muted));
            holder.tvScore.setTextColor(ctx.getColor(R.color.text_primary));
        }

        // 云端榜不允许删除他人成绩，本地榜支持删除
        if (cloudMode) {
            holder.btnDelete.setVisibility(View.GONE);
            holder.btnDelete.setOnClickListener(null);
        } else {
            holder.btnDelete.setVisibility(View.VISIBLE);
            holder.btnDelete.setOnClickListener(v -> {
                if (deleteListener != null) {
                    deleteListener.onDelete(record);
                }
            });
        }

        return convertView;
    }

    /** 行内控件的缓存（课件第 9 页提到的「内部类，缓存行控件，提高性能」） */
    private static class ViewHolder {
        TextView tvRank;
        TextView tvName;
        TextView tvTime;
        TextView tvScore;
        Button btnDelete;
    }
}
