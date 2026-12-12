import type { HTMLAttributes } from 'react';
function glyph(path: string) {
  return function Glyph({
    spin = false,
    className = '',
    ...props
  }: HTMLAttributes<HTMLSpanElement> & { spin?: boolean }) {
    return (
      <span
        aria-hidden="true"
        {...props}
        className={'anticon folio-icon ' + className + (spin ? ' anticon-spin' : '')}
      >
        <svg
          width="1em"
          height="1em"
          viewBox="0 0 24 24"
          fill="none"
          stroke="currentColor"
          strokeWidth="1.75"
          strokeLinecap="round"
          strokeLinejoin="round"
        >
          <path d={path} />
        </svg>
      </span>
    );
  };
}
export const HomeOutlined = glyph('M12 3a9 9 0 1 0 9 9M15 4l3-3 1 3 3 1-3 2-1 3-2-3-3-1zM3 13C-7 26 22 11 21 10M12 10a2 2 0 1 0 .1 4 2 2 0 0 0-.1-4');
export const DatabaseOutlined = glyph('M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5');
export const FolderOutlined = glyph('M2 8V5q0-2 2-2h5l3 3h8q2 0 2 2v11q0 2-2 2H4q-2 0-2-2V8zM3 10h18M14 16h4');
export const PushpinOutlined = glyph('M14 4H5Q3 4 3 6v13q0 2 2 2h13q2 0 2-2v-8M8 16l1-4L19 2l3 3-10 10z');
export const MessageOutlined = glyph('M19 11v5q0 3-3 3H9l-6 3v-15q0-3 3-3h5M15 6l3-5 1 4 4 1-4 2-1 4-2-4-4-1zM7 11h4M7 15h8');
export const ApiOutlined = glyph('M8 7l-6 5 6 5M16 7l6 5-6 5M14 3l-4 18');
export const MenuOutlined = glyph('M3 6h18M3 12h13M3 18h18');
export const MenuFoldOutlined = glyph('M3 4h18v16H3zM9 4v16M16 9l-3 3 3 3');
export const MenuUnfoldOutlined = glyph('M3 4h18v16H3zM9 4v16M14 9l3 3-3 3');
export const FileTextOutlined = glyph('M5 2h9l5 5v15H5zM14 2v6h5M9 12h6M9 16h4');
export const CloudUploadOutlined = glyph('M3 14v6h18v-6M12 15V3M7 8l5-5 5 5');
export const GlobalOutlined = glyph('M12 2a10 10 0 1 0 .01 0M2 12h20M12 2q-9 10 0 20 9-10 0-20');
export const ReloadOutlined = glyph('M20 9a8.5 8.5 0 1 0 0 6M20 4v5h-5');
export const SearchOutlined = glyph('M10 3a7 7 0 1 0 .01 0M15 15l6 6');
export const SendOutlined = glyph('M2 10l20-7-7 19-4-8zM11 14L22 3');
export const SunOutlined = glyph(
  'M12 7a5 5 0 1 0 .01 0M12 2v2M12 20v2M2 12h2M20 12h2M5 5l1 1M18 18l1 1M5 19l1-1M18 6l1-1',
);
export const MoonOutlined = glyph('M11 3A9 9 0 1 0 21 14Q10 16 11 3');
export const MonitorOutlined = glyph('M2 4h20v13H2zM12 17v3M8 21h8');
export const ArrowLeftOutlined = glyph('M21 12H3m7-7-7 7 7 7');
export const UserOutlined = glyph('M12 3a4 4 0 1 0 .01 0M4 21a8 6 0 0 1 16 0');
export const LockOutlined = glyph('M5 10h14v11H5zM8 10V7a4 4 0 0 1 8 0v3M12 14v3');
export const LoginOutlined = glyph('M13 4h7v16h-7M2 12h13M10 7l5 5-5 5');
export const LogoutOutlined = glyph('M10 4H3v16h7M9 12h13M17 7l5 5-5 5');
export const SafetyCertificateOutlined = glyph('M12 2l8 3v6q0 6-8 11-8-5-8-11V5zM8 11l3 3 5-5');
export const CameraOutlined = glyph('M2 7h5l2-3h6l2 3h5v13H2zM12 9a4 4 0 1 0 .01 0');
export const PictureOutlined = glyph('M3 4h18v16H3zM3 17l6-6 4 4 3-3 5 5M15 8h1');
export const ReadOutlined = glyph('M12 7L2 4v14l10 3 10-3V4zM12 7v14');
export const WarningOutlined = glyph('M12 3L2 20h20zM12 9v4M12 16v.5');
export const AppstoreOutlined = glyph('M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z');
export const InboxOutlined = glyph('M2 13l4-9h12l4 9v7H2zM2 13h6l2 3h4l2-3h6');
export const LoadingOutlined = glyph('M3 12a9 9 0 0 1 9-9');
export const DeleteOutlined = glyph('M3 6h18M9 6V3h6v3M5 6l1 15h12l1-15M10 10v7M14 10v7');
