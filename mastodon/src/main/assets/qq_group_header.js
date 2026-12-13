(function(){
	if(window.top!==window || location.origin!=='https://qun.qq.com' || location.pathname!=='/universal-share/share') return;
	function apply(){
		if(document.getElementById('abdl-qq-header-style')) return;
		var style=document.createElement('style');
		style.id='abdl-qq-header-style';
		style.textContent='#__nuxt .group-v2 .group-v2__nav-bar, #__nuxt .q-navbar-direction {display:none!important}';
		(document.head || document.documentElement).appendChild(style);
	}
	if(document.documentElement) apply();
	else document.addEventListener('DOMContentLoaded',apply,{once:true});
})();
