//! 一个交换链独占一个原生窗口，所有图元一次实例化提交。
use super::android::{Batch, ATLAS_WIDTH};
use raw_window_handle::{AndroidDisplayHandle, AndroidNdkWindowHandle};
use std::ptr::NonNull;
use wgpu::{util::DeviceExt, *};

pub struct Gpu {
    surface: Surface<'static>,
    device: Device,
    queue: Queue,
    config: SurfaceConfiguration,
    pipeline: RenderPipeline,
    texture: Texture,
    images: Texture,
    bind: BindGroup,
}
impl Gpu {
    // 彩色图集仅在需要时增长，离开应用列表后回收多余的行。
    fn image_atlas(device: &Device, height: u32) -> Texture {
        device.create_texture(&TextureDescriptor {
            label: Some("app/photo"),
            size: Extent3d {
                width: ATLAS_WIDTH as u32,
                height,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: TextureDimension::D2,
            format: TextureFormat::Rgba8Unorm,
            usage: TextureUsages::COPY_DST | TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        })
    }
    fn bind_atlases(
        device: &Device,
        pipeline: &RenderPipeline,
        mask: &Texture,
        images: &Texture,
    ) -> BindGroup {
        device.create_bind_group(&BindGroupDescriptor {
            label: None,
            layout: &pipeline.get_bind_group_layout(0),
            entries: &[
                BindGroupEntry {
                    binding: 0,
                    resource: BindingResource::TextureView(&mask.create_view(&Default::default())),
                },
                BindGroupEntry {
                    binding: 1,
                    resource: BindingResource::TextureView(
                        &images.create_view(&Default::default()),
                    ),
                },
            ],
        })
    }

    // 调用方保证窗口引用存活到交换链析构后。
    pub unsafe fn new(window: NonNull<std::ffi::c_void>, width: u32, height: u32) -> Option<Self> {
        let instance = Instance::new(&InstanceDescriptor {
            backends: Backends::VULKAN,
            ..Default::default()
        });
        let surface = instance
            .create_surface_unsafe(SurfaceTargetUnsafe::RawHandle {
                raw_display_handle: AndroidDisplayHandle::new().into(),
                raw_window_handle: AndroidNdkWindowHandle::new(window).into(),
            })
            .ok()?;
        let adapter = pollster::block_on(instance.request_adapter(&RequestAdapterOptions {
            compatible_surface: Some(&surface),
            ..Default::default()
        }))?;
        let (device, queue) =
            pollster::block_on(adapter.request_device(&DeviceDescriptor::default(), None)).ok()?;
        let mut config = surface.get_default_config(&adapter, width, height)?;
        config.format = surface
            .get_capabilities(&adapter)
            .formats
            .into_iter()
            .find(|f| matches!(f, TextureFormat::Rgba8Unorm | TextureFormat::Bgra8Unorm))?;
        surface.configure(&device, &config);
        let shader = device.create_shader_module(include_wgsl!("scene.wgsl"));
        let pipeline=device.create_render_pipeline(&RenderPipelineDescriptor{
            label:None,layout:None,
            vertex:VertexState{module:&shader,entry_point:Some("vs"),compilation_options:Default::default(),
                buffers:&[VertexBufferLayout{array_stride:56,step_mode:VertexStepMode::Instance,attributes:&vertex_attr_array![0=>Float32x4,1=>Float32x4,2=>Float32x4,3=>Float32x2]}]},
            fragment:Some(FragmentState{module:&shader,entry_point:Some("fs"),compilation_options:Default::default(),
                targets:&[Some(ColorTargetState{format:config.format,blend:Some(BlendState::PREMULTIPLIED_ALPHA_BLENDING),write_mask:ColorWrites::ALL})]}),
            primitive:PrimitiveState{topology:PrimitiveTopology::TriangleStrip,..Default::default()},
            depth_stencil:None,multisample:Default::default(),multiview:None,cache:None
        });
        let texture = device.create_texture(&TextureDescriptor {
            label: None,
            size: Extent3d {
                width: ATLAS_WIDTH as u32,
                height: 2048,
                depth_or_array_layers: 1,
            },
            mip_level_count: 1,
            sample_count: 1,
            dimension: TextureDimension::D2,
            format: TextureFormat::R8Unorm,
            usage: TextureUsages::COPY_DST | TextureUsages::TEXTURE_BINDING,
            view_formats: &[],
        });
        let images = Self::image_atlas(&device, 1);
        let bind = Self::bind_atlases(&device, &pipeline, &texture, &images);
        Some(Self {
            surface,
            device,
            queue,
            config,
            pipeline,
            texture,
            images,
            bind,
        })
    }
    pub fn draw(&mut self, b: &Batch, w: u32, h: u32) -> bool {
        if (self.config.width, self.config.height) != (w, h) {
            self.config.width = w;
            self.config.height = h;
            self.surface.configure(&self.device, &self.config)
        }
        let Ok(frame) = self.surface.get_current_texture() else {
            return false;
        };
        let view = frame.texture.create_view(&Default::default());
        self.queue.write_texture(
            self.texture.as_image_copy(),
            &b.alpha,
            TexelCopyBufferLayout {
                offset: 0,
                bytes_per_row: Some(ATLAS_WIDTH as u32),
                rows_per_image: None,
            },
            Extent3d {
                width: ATLAS_WIDTH as u32,
                height: (b.alpha.len() / ATLAS_WIDTH) as u32,
                depth_or_array_layers: 1,
            },
        );
        let rows = (b.rgba.len() / (ATLAS_WIDTH * 4)) as u32;
        let height = rows.max(1).next_power_of_two();
        if height > self.images.height() || height * 4 <= self.images.height() {
            self.images = Self::image_atlas(&self.device, height);
            self.bind =
                Self::bind_atlases(&self.device, &self.pipeline, &self.texture, &self.images);
        }
        if rows != 0 {
            self.queue.write_texture(
                self.images.as_image_copy(),
                &b.rgba,
                TexelCopyBufferLayout {
                    offset: 0,
                    bytes_per_row: Some(ATLAS_WIDTH as u32 * 4),
                    rows_per_image: None,
                },
                Extent3d {
                    width: ATLAS_WIDTH as u32,
                    height: rows,
                    depth_or_array_layers: 1,
                },
            );
        }
        let mut bytes = Vec::with_capacity(b.items.len() * 56);
        for q in &b.items {
            for n in [
                q.x,
                q.y,
                q.w,
                q.h,
                ((q.rgb >> 16) & 255) as f32 / 255.,
                ((q.rgb >> 8) & 255) as f32 / 255.,
                (q.rgb & 255) as f32 / 255.,
                1.,
                q.u as f32,
                q.v as f32,
                q.r,
                if q.rgba { 2. } else { q.text as u8 as f32 },
                w as f32,
                h as f32,
            ] {
                bytes.extend(n.to_le_bytes())
            }
        }
        let buffer = self.device.create_buffer_init(&util::BufferInitDescriptor {
            label: None,
            contents: &bytes,
            usage: BufferUsages::VERTEX,
        });
        let mut encoder = self.device.create_command_encoder(&Default::default());
        {
            let mut pass = encoder.begin_render_pass(&RenderPassDescriptor {
                color_attachments: &[Some(RenderPassColorAttachment {
                    view: &view,
                    resolve_target: None,
                    ops: Operations {
                        load: LoadOp::Clear(Color::TRANSPARENT),
                        store: StoreOp::Store,
                    },
                })],
                ..Default::default()
            });
            pass.set_pipeline(&self.pipeline);
            pass.set_bind_group(0, &self.bind, &[]);
            pass.set_vertex_buffer(0, buffer.slice(..));
            pass.draw(0..4, 0..b.items.len() as u32);
        }
        self.queue.submit([encoder.finish()]);
        frame.present();
        true
    }
}
