package com.novaris.lifesimulator.service.report;

import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportDocument;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportRow;
import com.novaris.lifesimulator.dto.decision.DecisionDtos.ReportSection;
import com.novaris.lifesimulator.service.agent.AgentJson;

/** Renders a {@link ReportDocument} as JSON, CSV or a print-ready HTML page. Pure formatting; no data is read or computed. */
public final class ReportExporter {

	private ReportExporter() {
	}

	public static String json(ReportDocument report) {
		return AgentJson.write(report);
	}

	/** One line per figure: {@code section,label,value}. Values that start with a formula character are neutralized. */
	public static String csv(ReportDocument report) {
		StringBuilder sb = new StringBuilder("section,label,value\r\n");
		for (ReportSection s : report.sections()) {
			for (ReportRow r : s.rows()) {
				sb.append(cell(s.title())).append(',').append(cell(r.label())).append(',').append(cell(r.value())).append("\r\n");
			}
			for (String note : s.notes()) {
				sb.append(cell(s.title())).append(',').append(cell("Note")).append(',').append(cell(note)).append("\r\n");
			}
		}
		for (String insight : report.insights()) {
			sb.append(cell("Insights")).append(',').append(cell("Insight")).append(',').append(cell(insight)).append("\r\n");
		}
		for (String a : report.assumptions()) {
			sb.append(cell("Assumptions")).append(',').append(cell("Assumption")).append(',').append(cell(a)).append("\r\n");
		}
		for (String l : report.limitations()) {
			sb.append(cell("Limitations")).append(',').append(cell("Limitation")).append(',').append(cell(l)).append("\r\n");
		}
		return sb.toString();
	}

	static String cell(String value) {
		String v = value == null ? "" : value.replace("\r", " ").replace("\n", " ");
		// Spreadsheet programs run text that starts with = + - @ as a formula; a leading apostrophe keeps it text.
		if (!v.isEmpty() && "=+-@".indexOf(v.charAt(0)) >= 0 && !v.matches("-?[0-9$].*")) {
			v = "'" + v;
		}
		return "\"" + v.replace("\"", "\"\"") + "\"";
	}

	public static String html(ReportDocument report) {
		StringBuilder sb = new StringBuilder();
		sb.append("<!DOCTYPE html><html lang=\"en\"><head><meta charset=\"utf-8\"><title>").append(esc(report.title())).append("</title>")
				.append("<style>body{font:14px/1.5 system-ui,sans-serif;max-width:860px;margin:2rem auto;padding:0 1rem;color:#1b1f24}")
				.append("h1{font-size:1.6rem}h2{font-size:1.1rem;margin-top:1.8rem;border-bottom:1px solid #d0d7de;padding-bottom:.2rem}")
				.append("table{border-collapse:collapse;width:100%}td{padding:.25rem .5rem;border-bottom:1px solid #eaeef2;vertical-align:top}")
				.append("td:first-child{width:45%;color:#57606a}.note{color:#57606a;margin:.2rem 0}.meta{color:#57606a}")
				.append("@media print{body{margin:0}h2{break-after:avoid}table{break-inside:avoid}}</style></head><body>");
		sb.append("<h1>").append(esc(report.title())).append("</h1>");
		sb.append("<p class=\"meta\">").append(esc(report.subject())).append(" &middot; engine ").append(esc(report.engineVersion()))
				.append(" &middot; ").append(esc(String.valueOf(report.createdAt()))).append("</p>");
		for (ReportSection s : report.sections()) {
			sb.append("<h2>").append(esc(s.title())).append("</h2>");
			if (!s.rows().isEmpty()) {
				sb.append("<table>");
				for (ReportRow r : s.rows()) {
					sb.append("<tr><td>").append(esc(r.label())).append("</td><td>").append(esc(r.value())).append("</td></tr>");
				}
				sb.append("</table>");
			}
			for (String note : s.notes()) {
				sb.append("<p class=\"note\">").append(esc(note)).append("</p>");
			}
		}
		list(sb, "Insights", report.insights());
		list(sb, "Assumptions", report.assumptions());
		list(sb, "Limitations", report.limitations());
		return sb.append("</body></html>").toString();
	}

	private static void list(StringBuilder sb, String title, java.util.List<String> items) {
		if (items.isEmpty()) {
			return;
		}
		sb.append("<h2>").append(title).append("</h2><ul>");
		items.forEach(i -> sb.append("<li>").append(esc(i)).append("</li>"));
		sb.append("</ul>");
	}

	static String esc(String s) {
		if (s == null) {
			return "";
		}
		return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&#39;");
	}
}
