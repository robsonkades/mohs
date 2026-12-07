import type {ComponentProps} from "react";
import {Link, useRouterState} from "@tanstack/react-router";
import {useQuery} from "@tanstack/react-query";
import {Layers3, LayoutDashboard} from "lucide-react";
import {
    Sidebar,
    SidebarContent,
    SidebarFooter,
    SidebarGroup,
    SidebarGroupContent,
    SidebarGroupLabel,
    SidebarHeader,
    SidebarMenu,
    SidebarMenuButton,
    SidebarMenuItem,
    SidebarTrigger,
    useSidebar,
} from "@/components/ui/sidebar";
import {IconActivity, IconListChecks, IconServer} from "@/components/Icons";
import {fetchJobs} from "../lib/api";
import {queryKeys} from "../lib/queryKeys";
import {messages, UI_LOCALE} from "../lib/locale";

export const NAV_ITEMS = [
  { to: "/", ...messages.navigation.overview, icon: LayoutDashboard },
  { to: "/jobs", ...messages.navigation.jobs, icon: IconListChecks },
  { to: "/executions", ...messages.navigation.executions, icon: IconActivity },
  { to: "/capacity", ...messages.navigation.capacity, icon: IconServer },
] as const;

export function activeNavItem(pathname: string) {
  if (pathname.endsWith("/runners")) return { to: "/capacity", ...messages.navigation.runners };
  if (pathname.endsWith("/rate-limits")) return { to: "/capacity", ...messages.navigation.rateLimits };
  return NAV_ITEMS.find((item) => (item.to === "/" ? pathname === "/" : pathname.startsWith(item.to)));
}

export function AppSidebar(props: ComponentProps<typeof Sidebar>) {
  const pathname = useRouterState({ select: (s) => s.location.pathname });
  const { setOpenMobile } = useSidebar();
  const jobs = useQuery({ queryKey: queryKeys.jobs(), queryFn: ({ signal }) => fetchJobs(signal) });
  const currentItem = activeNavItem(pathname);

  return (
    <Sidebar collapsible="icon" {...props}>
      <SidebarHeader className="workspace-brand group-data-[collapsible=icon]:px-2">
        <SidebarMenu>
          <SidebarMenuItem>
            <SidebarMenuButton asChild className="h-10 gap-3 hover:bg-transparent data-[slot=sidebar-menu-button]:p-0!">
              <Link to="/" onClick={() => setOpenMobile(false)} aria-label="Mohs — Visão geral">
                <span className="mohs-mark" aria-hidden="true"><span /><span /><span /></span>
                <span className="text-[28px] font-semibold tracking-[-0.05em] group-data-[collapsible=icon]:hidden">mohs<span className="text-primary">.</span></span>
              </Link>
            </SidebarMenuButton>
          </SidebarMenuItem>
        </SidebarMenu>
      </SidebarHeader>
      <SidebarContent className="gap-0" role="navigation" aria-label={messages.mainNavigation}>
        <div className="workspace-context group-data-[collapsible=icon]:hidden">
          <span className="workspace-context-icon"><Layers3 size={17} aria-hidden="true" /></span>
          <div><p>{messages.workspace}</p><small>{messages.workspaceDescription}</small></div>
        </div>
        <SidebarGroup className="px-3 pt-0 group-data-[collapsible=icon]:px-2">
          <SidebarGroupLabel className="mb-[13px] h-auto px-[13px] text-[9px] font-semibold uppercase tracking-[0.12em] text-muted-foreground">{messages.operations}</SidebarGroupLabel>
          <SidebarGroupContent>
            <SidebarMenu className="gap-[5px]">
              {NAV_ITEMS.map(({ to, label, icon: Icon }) => {
                const isActive = currentItem?.to === to;
                return (
                  <SidebarMenuItem key={to}>
                    <SidebarMenuButton asChild isActive={isActive} tooltip={label} className="workspace-nav-link">
                      <Link to={to} onClick={() => setOpenMobile(false)} aria-current={isActive ? "page" : undefined}>
                        <Icon />
                        <span>{label}</span>
                        {to === "/jobs" && jobs.data && <small className="ml-auto text-[10px] text-muted-foreground group-data-[collapsible=icon]:hidden" aria-label={`${jobs.data.length} jobs cadastrados`}>{jobs.data.length.toLocaleString(UI_LOCALE)}</small>}
                      </Link>
                    </SidebarMenuButton>
                  </SidebarMenuItem>
                );
              })}
            </SidebarMenu>
          </SidebarGroupContent>
        </SidebarGroup>
      </SidebarContent>
      <SidebarFooter className="workspace-sidebar-footer group-data-[collapsible=icon]:px-2">
        <div className="space-y-1 group-data-[collapsible=icon]:hidden"><p>{messages.operational}</p><p className="text-muted-foreground">{messages.applicationData}</p></div>
        <div className="workspace-sidebar-bottom"><span className="group-data-[collapsible=icon]:hidden">MOHS / SCHEDULER</span><SidebarTrigger className="hidden min-[761px]:inline-flex" /></div>
      </SidebarFooter>
    </Sidebar>
  );
}
