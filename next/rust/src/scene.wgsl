struct V {
    @builtin(position) position: vec4f,
    @location(0) local: vec2f,
    @location(1) size: vec2f,
    @location(2) color: vec4f,
    @location(3) info: vec4f,
}
@group(0) @binding(0) var atlas: texture_2d<f32>;
@group(0) @binding(1) var images: texture_2d<f32>;
@vertex fn vs(@builtin(vertex_index) i:u32, @location(0) bounds:vec4f,
    @location(1) color:vec4f, @location(2) info:vec4f, @location(3) screen:vec2f) -> V {
    let corner=vec2f(f32(i & 1u),f32(i >> 1u));
    let p=corner*bounds.zw;
    var v:V;
    v.position=vec4f((p+bounds.xy)/screen*vec2f(2.,-2.)+vec2f(-1.,1.),0.,1.);
    v.local=p;
    v.size=bounds.zw;
    v.color=color;
    v.info=info;
    return v;
}
@fragment fn fs(v:V)->@location(0) vec4f {
    var alpha=1.;
    // 预乘图像直接参与源覆盖混合，不使用主题色。
    if v.info.w>1.5 {
        return textureLoad(images,vec2i(v.local+v.info.xy),0);
    }
    if v.info.w>0. {
        alpha=textureLoad(atlas,vec2i(v.local+v.info.xy),0).r;
    } else {
        let r=min(v.info.z,min(v.size.x,v.size.y)*0.5);
        let d=abs(v.local-v.size*0.5)-v.size*0.5+vec2f(r);
        alpha=clamp(r-length(max(d,vec2f(0.)))-min(max(d.x,d.y),0.)+0.5,0.,1.);
    }
    return vec4f(v.color.rgb*alpha,alpha);
}
