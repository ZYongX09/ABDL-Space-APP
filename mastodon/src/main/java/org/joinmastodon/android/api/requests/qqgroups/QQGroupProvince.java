package org.joinmastodon.android.api.requests.qqgroups;

import java.util.List;
import java.util.regex.Pattern;

/** Province-level GB codes. These identifiers do not depend on locale or device location. */
public final class QQGroupProvince{
	public static final String BEIJING="11", SHANGHAI="31";

	private QQGroupProvince(){}

	private record Entry(Province province, Pattern aliases){}
	public record Province(String code, String name){}

	private static Entry province(String code, String name, String... aliases){
		StringBuilder pattern=new StringBuilder(Pattern.quote(name));
		for(String alias:aliases){
			pattern.append('|');
			boolean latin=alias.charAt(0)<128;
			if(latin) pattern.append("(?<![A-Za-z])");
			pattern.append(Pattern.quote(alias));
			if(latin) pattern.append("(?![A-Za-z])");
		}
		return new Entry(new Province(code, name), Pattern.compile(pattern.toString(), Pattern.CASE_INSENSITIVE));
	}

	private static final List<Entry> ENTRIES=List.of(
			province(BEIJING, "北京", "Beijing"), province("12", "天津", "Tianjin"),
			province("13", "河北", "Hebei"), province("14", "山西", "Shanxi"),
			province("15", "内蒙古", "内蒙", "內蒙", "Inner Mongolia"),
			province("21", "辽宁", "遼寧", "Liaoning"), province("22", "吉林", "Jilin"), province("23", "黑龙江", "黑龍江", "Heilongjiang"),
			province(SHANGHAI, "上海", "Shanghai"), province("32", "江苏", "江蘇", "Jiangsu"), province("33", "浙江", "Zhejiang"),
			province("34", "安徽", "Anhui"), province("35", "福建", "Fujian"), province("36", "江西", "Jiangxi"), province("37", "山东", "山東", "Shandong"),
			province("41", "河南", "Henan"), province("42", "湖北", "Hubei"), province("43", "湖南", "Hunan"),
			province("44", "广东", "廣東", "Guangdong"), province("45", "广西", "廣西", "Guangxi"), province("46", "海南", "Hainan"),
			province("50", "重庆", "重慶", "Chongqing"), province("51", "四川", "Sichuan"), province("52", "贵州", "貴州", "Guizhou"),
			province("53", "云南", "雲南", "Yunnan"), province("54", "西藏", "Tibet", "Xizang"),
			province("61", "陕西", "陝西", "Shaanxi"), province("62", "甘肃", "甘肅", "Gansu"), province("63", "青海", "Qinghai"),
			province("64", "宁夏", "寧夏", "Ningxia"), province("65", "新疆", "Xinjiang"),
			province("71", "台湾", "臺灣", "台灣", "Taiwan"), province("81", "香港", "Hong Kong", "Hongkong"),
			province("82", "澳门", "澳門", "Macao", "Macau")
	);
	private static final List<Province> ALL=List.copyOf(ENTRIES.stream().map(Entry::province).collect(java.util.stream.Collectors.toList()));

	public static List<Province> all(){ return ALL; }

	public static String name(String code){
		for(Province province:ALL){
			if(province.code().equals(code)) return province.name();
		}
		return null;
	}

	/** Use a province only when one distinct known region occurs. No GPS, IP or profile lookup. */
	public static String inferOrBeijing(String groupName){
		String match=null;
		if(groupName!=null){
			for(Entry entry:ENTRIES){
				if(!entry.aliases().matcher(groupName).find()) continue;
				if(match!=null) return BEIJING;
				match=entry.province().code();
			}
		}
		return match==null ? BEIJING : match;
	}
}
