import { defineCollection, z } from 'astro:content';
import { glob } from 'astro/loaders';

// 长文：type 预留 note / log，便于后续扩展内容形态
const posts = defineCollection({
  loader: glob({
    pattern: '**/*.{md,mdx}',
    base: './src/content/posts',
    // generated/ 是构建期快照目录，去掉前缀后 id 仍等于 slug，URL 保持不变
    generateId: ({ entry }) =>
      entry
        .replace(/\\/g, '/')
        .replace(/^generated\//, '')
        .replace(/\.(md|mdx)$/i, '')
  }),
  schema: z.object({
    title: z.string(),
    description: z.string().default(''),
    date: z.coerce.date(),
    status: z.enum(['draft', 'published']).default('published'),
    type: z.enum(['article', 'note', 'log']).default('article'),
    no: z.number().int().positive().optional(),
    tags: z.array(z.string()).default([]),
    cover: z.string().optional()
  })
});

// 动态已迁移到后端 DB（/blog/v1/moments），这里只保留长文集合
export const collections = { posts };
